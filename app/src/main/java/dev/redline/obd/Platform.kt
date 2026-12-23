package dev.redline.obd

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import dev.redline.obd.core.AlertEvent
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.transport.ConnectTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// ====================================================================== GPS + accelerometer

/**
 * Phone sensors that feed the same pipeline as the car: GPS speed and altitude (plus the route,
 * recorded as gps.lat/gps.lon for the log map) and a G-meter from the accelerometer.
 *
 * Reference counted: anything that needs the sensors calls [acquire] with its own name and
 * [release] when done (the service while connected, the performance screen while open), and the
 * sensors run only while at least one user remains. That keeps GPS off, and the battery happy,
 * when nobody needs it.
 */
class PhoneSensors(private val app: RedlineApp) : LocationListener, SensorEventListener {
    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sm = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var gpsOn = false
    private var accelOn = false
    private val users = HashSet<String>()

    // G-meter state
    private var gravity = FloatArray(3)
    private var hasLinear = false
    private var smoothLong = 0f
    private var smoothLat = 0f
    private var zeroLong = 0f
    private var zeroLat = 0f
    private var lastPublish = 0L

    // Barometer state. Pressure gives altitude changes accurate to about a metre, far steadier than
    // GPS altitude, but its absolute level drifts with the weather. So we take the shape from the
    // barometer and slowly pull its level towards GPS altitude (over a few minutes) whenever GPS
    // has a fix. Without GPS it still reads relative height, which is all grade and climb need.
    private var baroOn = false
    private var smoothHpa = Double.NaN
    private var baroOffset = Double.NaN
    private var anchorWeight = 0.0
    private var baroSince = 0L
    private var lastBaroPublish = 0L
    private var lastBaroRaw = Double.NaN
    private val baroListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val hpa = e.values[0].toDouble()
            if (hpa < 300 || hpa > 1100) return
            smoothHpa = if (smoothHpa.isNaN()) hpa else smoothHpa + 0.15 * (hpa - smoothHpa)
            val now = System.currentTimeMillis()
            if (now - lastBaroPublish < 1000) return
            lastBaroPublish = now
            val raw = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, smoothHpa.toFloat()).toDouble()
            lastBaroRaw = raw
            app.obd.setBaroRaw(raw)
            // Until GPS has given the barometer its level, the reading can be 30 m or more off (it assumes
            // standard weather). With GPS on, wait up to 20 s for that before showing it.
            if (baroOffset.isNaN() && gpsOn && now - baroSince < 20_000) return
            val alt = raw + (baroOffset.takeIf { !it.isNaN() } ?: 0.0)
            app.obd.publishExternal(mapOf(Calculated.BARO_ALT.key to alt))
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /** True if this phone has a barometer, so grade and climb will be precise rather than GPS-based. */
    val hasBarometer: Boolean get() = sm.getDefaultSensor(Sensor.TYPE_PRESSURE) != null

    fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Synchronized fun acquire(who: String) { users += who; update() }
    @Synchronized fun release(who: String) { users -= who; update() }

    /** Start or stop GPS and the accelerometer to match current users, settings and permissions. */
    @SuppressLint("MissingPermission")
    @Synchronized fun update() {
        val s = app.store.settings.value
        val want = users.isNotEmpty()
        val wantGps = want && s.gpsLogging && hasLocationPermission()
        if (wantGps && !gpsOn) {
            runCatching {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, this, Looper.getMainLooper())
                gpsOn = true
            }
        } else if (!wantGps && gpsOn) {
            lm.removeUpdates(this); gpsOn = false
        }
        val wantAccel = want && s.gSensor
        if (wantAccel && !accelOn) {
            val lin = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            val acc = lin ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (acc != null) {
                hasLinear = lin != null
                sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME)
                accelOn = true
            }
        } else if (!wantAccel && accelOn) {
            sm.unregisterListener(this); accelOn = false
        }
        // The barometer needs no permission and uses very little power, so it runs whenever
        // anything is connected, giving grade and climb even with GPS logging off.
        if (want && !baroOn) {
            sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
                sm.registerListener(baroListener, it, SensorManager.SENSOR_DELAY_NORMAL)
                baroOn = true; baroSince = System.currentTimeMillis()
            }
        } else if (!want && baroOn) {
            sm.unregisterListener(baroListener); baroOn = false; smoothHpa = Double.NaN
            app.obd.setBaroRaw(Double.NaN)
        }
    }

    /**
     * Treat the current reading as zero (car stationary on level ground). Corrects for a phone mount
     * that isn't perfectly upright.
     */
    fun calibrate() { zeroLong = smoothLong + zeroLong; zeroLat = smoothLat + zeroLat }

    /**
     * GPS reports height above a mathematical ellipsoid, which differs from height above sea level
     * by up to 100 m depending on where you are (about 30 m across the eastern US). Android 14 and
     * later can convert it; the conversion reads a data file the first time, so it runs off the main
     * thread. Older versions keep the ellipsoid height.
     */
    override fun onLocationChanged(l: Location) {
        if (Build.VERSION.SDK_INT >= 34 && l.hasAltitude() && !l.hasMslAltitude()) {
            app.scope.launch(Dispatchers.IO) {
                runCatching { mslConverter.addMslAltitudeToLocation(app, l) }
                withContext(Dispatchers.Main) { onFix(l) }
            }
        } else onFix(l)
    }

    @delegate:androidx.annotation.RequiresApi(34)
    private val mslConverter by lazy { android.location.altitude.AltitudeConverter() }

    private fun onFix(l: Location) {
        val out = HashMap<String, Double>()
        if (l.hasSpeed()) out[Calculated.GPS_SPEED.key] = l.speed * 3.6
        if (l.hasAltitude()) {
            val alt = if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude()) l.mslAltitudeMeters else l.altitude
            out[Calculated.GPS_ALT.key] = alt
            // Give the barometer its level from GPS. The first fixes after start-up are often tens of
            // metres out, so each fix is weighted by how accurate GPS says its height is, and the level
            // is the weighted average so far. Once settled, new fixes only nudge it (weather drift).
            val vAcc = if (Build.VERSION.SDK_INT >= 26 && l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble()
                else if (l.hasAccuracy()) l.accuracy * 1.5 else 30.0
            if (!lastBaroRaw.isNaN() && vAcc < 40) {
                val target = alt - lastBaroRaw
                val w = 1.0 / (vAcc.coerceAtLeast(2.0) * vAcc.coerceAtLeast(2.0))
                anchorWeight += w
                baroOffset = if (baroOffset.isNaN()) target else baroOffset + (w / anchorWeight).coerceAtLeast(0.005) * (target - baroOffset)
            }
        }
        app.obd.publishExternal(out)
        app.obd.record(mapOf("gps.lat" to l.latitude, "gps.lon" to l.longitude))
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    /**
     * Turn raw acceleration into longitudinal and lateral g. We prefer the linear-acceleration sensor
     * (gravity already removed); otherwise a low-pass filter estimates gravity. Values are smoothed
     * and published at most 10 times a second.
     */
    override fun onSensorChanged(e: SensorEvent) {
        val a = if (hasLinear) e.values.copyOf() else {
            // Remove gravity with a low-pass filter when there's no linear-acceleration sensor.
            for (i in 0..2) gravity[i] = 0.9f * gravity[i] + 0.1f * e.values[i]
            FloatArray(3) { e.values[it] - gravity[it] }
        }
        // Phone faces the driver: forward is out of the back of the phone (-Z).
        val long = -a[2] / 9.81f
        val lat = when (app.store.settings.value.phoneMount) {
            1 -> -a[1] / 9.81f   // landscape, top of phone to the left
            2 -> a[1] / 9.81f    // landscape, top to the right
            else -> a[0] / 9.81f // portrait
        }
        smoothLong = 0.85f * smoothLong + 0.15f * (long - zeroLong)
        smoothLat = 0.85f * smoothLat + 0.15f * (lat - zeroLat)
        val now = System.currentTimeMillis()
        if (now - lastPublish >= 100) {
            lastPublish = now
            app.obd.publishExternal(mapOf(Calculated.G_LONG.key to smoothLong.toDouble(), Calculated.G_LAT.key to smoothLat.toDouble()))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

// ====================================================================== alerts

/**
 * Plays a tone and/or speaks when an alert threshold is crossed, e.g. "Coolant temperature high,
 * 232 degrees". Text-to-speech is created on the first alert, not at startup, so it costs nothing
 * for people who never set an alert.
 */
class AlertPlayer(private val app: RedlineApp) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }

    fun start(scope: CoroutineScope) {
        scope.launch {
            app.obd.alerts.collect { e -> withContext(Dispatchers.Main) { play(e) } }
        }
    }

    /** The spoken text for an alert. Unit symbols are replaced with words so TTS reads them naturally. */
    fun describe(e: AlertEvent): String {
        val s = app.store.settings.value
        val fmt = UnitFormatter(s)
        val m = MetricCatalog.find(e.rule.key, app.store.customPids.value) ?: return "Alert"
        val unitWord = when (fmt.unit(m)) {
            "°F" -> "degrees"; "°C" -> "degrees"; "V" -> "volts"; "mph" -> "miles per hour"; "km/h" -> "kilometres per hour"
            "psi" -> "p s i"; "rpm" -> "r p m"; "%" -> "percent"; else -> fmt.unit(m)
        }
        return "${m.name} ${if (e.rule.above) "high" else "low"}, ${fmt.format(m, e.value)} $unitWord"
    }

    private fun play(e: AlertEvent) {
        val s = app.store.settings.value
        if (s.alertSounds) tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
        if (s.alertVoice) {
            val text = describe(e)
            val t = tts
            if (t == null) {
                tts = TextToSpeech(app) { status ->
                    ttsReady = status == TextToSpeech.SUCCESS
                    if (ttsReady) { tts?.language = Locale.getDefault(); speak(text) }
                }
            } else if (ttsReady) speak(text)
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "alert-${System.nanoTime()}")
    }
}

// ====================================================================== auto start

/**
 * When the car's own Bluetooth (stereo or hands-free) connects, start talking to the OBD adapter;
 * when it disconnects, stop and save the log. OBD dongles never connect to the phone by
 * themselves, so the car's stereo is the reliable "I'm in the car" signal.
 *
 * Registered in the manifest for ACL_CONNECTED/ACL_DISCONNECTED, so it works even when the app
 * isn't running. It connects to the last adapter used (settings.lastTarget).
 */
class AutoStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? RedlineApp ?: return
        val s = app.store.settings.value
        if (s.autoStartDevice.isBlank()) return
        @Suppress("DEPRECATION")
        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        if (dev?.address != s.autoStartDevice) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val target = ConnectTarget.decode(s.lastTarget) ?: return
                if (app.obd.state.value is ConnState.Connected || app.obd.state.value is ConnState.Connecting) return
                app.obd.log("Car Bluetooth (${s.autoStartDeviceName.ifBlank { dev.address }}) connected: starting")
                runCatching { app.obd.connect(target) }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (s.autoStopOnDisconnect) {
                app.obd.log("Car Bluetooth disconnected: stopping and saving the log")
                app.obd.disconnect()
            }
        }
    }
}

// ====================================================================== widget

/** Home-screen widget showing three live values (Settings › Automation chooses which). */
class LiveWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        (context.applicationContext as? RedlineApp)?.let { Integrations.renderWidgets(it) }
    }
}

// ====================================================================== broadcast, upload, widget refresh

/**
 * Ways for other apps to use Redline's live data:
 *
 * Broadcast (for Tasker, Automate, MacroDroid...): once a second while connected, if enabled,
 * an intent with action [ACTION_LIVE] is broadcast. Extras: "state" ("connected"), "vehicle"
 * (profile name), and one Double extra per live value, keyed by metric key ("01.0C" RPM,
 * "01.0D" speed, "calc.boost"...) in canonical units (km/h, °C, kPa). Each value is also sent
 * under a variable-friendly name ([variableName]: "pid_01_0C", "calc_boost") for apps like Tasker.
 *
 * HTTP upload: every N seconds while connected, POST application/json to the user's URL:
 *     {"time": 1765465200000, "vehicle": "My car", "vin": "...", "values": {"01.0C": 2450, ...}}
 * Failed uploads back off (up to 6× the interval) so a dead server doesn't drain the battery.
 */
object Integrations {
    const val ACTION_LIVE = "dev.redline.obd.LIVE_DATA"

    /**
     * The key as a variable-friendly name: dots become underscores, and keys that start with a
     * digit get a "pid_" prefix ("01.0C" -> "pid_01_0C", "calc.boost" -> "calc_boost"). Tasker and
     * similar apps turn extras into variables, which can't contain dots or start with a digit.
     */
    fun variableName(key: String): String =
        key.replace('.', '_').let { if (it.first().isDigit()) "pid_$it" else it }

    fun start(app: RedlineApp, scope: CoroutineScope) {
        // Tasker/automation broadcast, once a second
        scope.launch {
            while (isActive) {
                delay(1_000)
                if (!app.store.settings.value.broadcastValues) continue
                val st = app.obd.state.value
                if (st !is ConnState.Connected) continue
                val i = Intent(ACTION_LIVE)
                i.putExtra("state", "connected")
                i.putExtra("vehicle", app.store.activeProfile().name)
                for ((k, v) in app.obd.values.value) if (!v.isNaN()) {
                    i.putExtra(k, v)
                    i.putExtra(variableName(k), v)
                }
                app.sendBroadcast(i)
            }
        }
        // Web upload
        scope.launch(Dispatchers.IO) {
            var failures = 0
            while (isActive) {
                val s = app.store.settings.value
                delay((s.uploadIntervalS.coerceIn(1, 600) * 1000L) * (1 + minOf(failures, 5)))
                if (s.uploadUrl.isBlank() || app.obd.state.value !is ConnState.Connected) continue
                val body = JSONObject().apply {
                    put("time", System.currentTimeMillis())
                    put("vehicle", app.store.activeProfile().name)
                    app.obd.vehicle.value?.vin?.let { put("vin", it) }
                    put("values", JSONObject().apply { app.obd.values.value.forEach { (k, v) -> if (!v.isNaN() && !v.isInfinite()) put(k, v) } })
                }
                failures = if (post(s.uploadUrl, body.toString())) 0 else failures + 1
            }
        }
        // Widget refresh every 5 s while connected, and on state changes
        scope.launch {
            app.obd.state.collectLatest { st ->
                renderWidgets(app)
                while (st is ConnState.Connected && isActive) { delay(5_000); renderWidgets(app) }
            }
        }
    }

    /** POST [json] to [url]. True for a 2xx response; any error counts as a failure. */
    private fun post(url: String, json: String): Boolean = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 5_000; c.readTimeout = 5_000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toByteArray()) }
        val ok = c.responseCode in 200..299
        c.disconnect()
        ok
    }.getOrDefault(false)

    /** Redraw every placed widget with the latest values. Tapping the widget opens the app. */
    fun renderWidgets(app: RedlineApp) {
        val mgr = AppWidgetManager.getInstance(app)
        val ids = mgr.getAppWidgetIds(ComponentName(app, LiveWidget::class.java))
        if (ids.isEmpty()) { app.obd.unsubscribe("widget"); return }
        val s = app.store.settings.value
        // Keep the widget's sensors polled while the app is in the background. CAN signals are left out
        // because listening for them would replace normal polling.
        app.obd.subscribe("widget", s.widgetKeys.filterNot { it.startsWith("can.") }.toSet())
        val fmt = UnitFormatter(s)
        val vals = app.obd.values.value
        val rv = RemoteViews(app.packageName, R.layout.widget_live)
        val st = app.obd.state.value
        rv.setTextViewText(R.id.w_status, when (st) {
            is ConnState.Connected -> "Redline · ${st.target.label}"
            is ConnState.Connecting -> "Redline · connecting"
            else -> "Redline · not connected"
        })
        val slots = listOf(R.id.w_v1 to R.id.w_l1, R.id.w_v2 to R.id.w_l2, R.id.w_v3 to R.id.w_l3)
        for ((i, slot) in slots.withIndex()) {
            val m = s.widgetKeys.getOrNull(i)?.let { MetricCatalog.find(it, app.store.customPids.value) }
            rv.setTextViewText(slot.first, if (m == null) "—" else fmt.format(m, vals[m.key]))
            rv.setTextViewText(slot.second, if (m == null) "" else "${m.short} ${fmt.unit(m)}".trim())
        }
        val open = android.app.PendingIntent.getActivity(app, 1, Intent(app, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        rv.setOnClickPendingIntent(R.id.widget_root, open)
        mgr.updateAppWidget(ids, rv)
    }
}
