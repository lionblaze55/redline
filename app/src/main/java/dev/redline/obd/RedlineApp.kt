package dev.redline.obd

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import dev.redline.obd.core.ObdManager
import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.transport.BleTransport
import dev.redline.obd.core.transport.ClassicBtTransport
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.core.transport.DemoTransport
import dev.redline.obd.core.transport.Transport
import dev.redline.obd.core.transport.TransportException
import dev.redline.obd.core.transport.WifiTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Application object and the app's composition root: it builds the long-lived pieces once and
 * wires them together. There is no dependency-injection framework; screens reach these through
 * the app instance.
 *
 *  - [store]: settings, dashboards, custom PIDs, profiles, alerts, DBC.
 *  - [obd]: the ObdManager that owns the adapter connection and live values.
 *  - [sensors]: GPS and accelerometer, running while connected or while a screen needs them.
 *  - [alertPlayer]: tones and speech for alert rules.
 *  - [updates]: checks GitHub for a newer release (on launch and from Settings › Updates).
 * Integrations (Tasker broadcast, HTTP upload, widget refresh) are started here too.
 *
 * Everything lives as long as the process, which the foreground [ObdService] keeps alive while
 * an adapter is connected.
 */
class RedlineApp : Application() {
    lateinit var store: Store; private set
    lateinit var obd: ObdManager; private set
    lateinit var sensors: PhoneSensors; private set
    lateinit var alertPlayer: AlertPlayer; private set
    lateinit var updates: UpdateChecker; private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = Store(this)
        updates = UpdateChecker(scope, runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "0")
        createChannel()
        obd = ObdManager(
            scope = scope,
            transportFactory = ::createTransport,
            settings = { store.settings.value },
            customPids = { store.customPids.value },
            sessions = SessionStore(File(filesDir, "sessions")),
            profile = { store.activeProfile() },
            alertRules = { store.alerts.value },
            dbc = { store.dbc.value },
            onLinkChanged = { up, label -> onLink(up, label) },
            onCarIdentified = ::onCar,
        )
        sensors = PhoneSensors(this)
        alertPlayer = AlertPlayer(this).also { it.start(scope) }
        Integrations.start(this, scope)
    }

    /**
     * Build the transport for what the user picked. Passed to ObdManager so core/ never touches Android
     * Bluetooth APIs directly.
     */
    private fun createTransport(target: ConnectTarget, log: (String) -> Unit): Transport {
        val bt = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        return when (target) {
            is ConnectTarget.Classic -> {
                if (bt == null || !bt.isEnabled) throw TransportException("Bluetooth is off")
                ClassicBtTransport(bt, target.address, target.name, log)
            }
            is ConnectTarget.Ble -> {
                if (bt == null || !bt.isEnabled) throw TransportException("Bluetooth is off")
                BleTransport(this, bt, target.address, target.name, log)
            }
            is ConnectTarget.Wifi -> WifiTransport(target.host, target.port, log)
            is ConnectTarget.Demo -> DemoTransport(target.legacyKLine, j1939 = target.j1939)
        }
    }

    /**
     * A car has been connected and identified. If one of the saved vehicles has this VIN, switch to
     * it (and so to its dashboard); then hand the sensor list to the store so Auto dashboards match
     * the car. The simulator never switches vehicles and its sensors aren't remembered.
     */
    private fun onCar(vin: String?, supported: Set<Int>, target: ConnectTarget) {
        val sim = target is ConnectTarget.Demo
        if (!sim && !vin.isNullOrBlank()) {
            store.profiles.value.firstOrNull { it.vin == vin }?.let { p ->
                if (p.id != store.settings.value.activeProfile) {
                    store.update { it.copy(activeProfile = p.id) }
                    obd.log("Recognised ${p.name} by its VIN")
                }
            }
        }
        store.setDetected(supported, remember = !sim)
    }

    /** Link up: start the phone sensors and the foreground service. Link down: stop both. */
    private fun onLink(up: Boolean, label: String) {
        // Sensor callbacks are registered on the main looper.
        android.os.Handler(mainLooper).post { if (up) sensors.acquire("link") else sensors.release("link") }
        if (!up) store.clearSimulated()
        val i = Intent(this, ObdService::class.java)
        if (up) {
            i.putExtra(ObdService.EXTRA_LABEL, label)
            runCatching { ContextCompat.startForegroundService(this, i) }
        } else {
            runCatching { stopService(i) }
        }
    }

    /**
     * Low-importance notification channel for the "Connected to ..." notification the foreground service
     * needs.
     */
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Adapter connection", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Redline is connected to your OBD adapter"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    companion object {
        const val CHANNEL = "link"
        lateinit var instance: RedlineApp; private set
    }
}
