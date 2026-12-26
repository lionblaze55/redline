package dev.redline.obd

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.ui.RedlineRoot
import dev.redline.obd.ui.theme.RedlineTheme

/**
 * The only activity. Hosts the Compose UI (RedlineRoot), keeps the screen on while connected
 * if the user wants that, and auto-connects to the last adapter on launch when enabled.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as RedlineApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by app.store.settings.collectAsState()
            val state by app.obd.state.collectAsState()
            LaunchedEffect(settings.keepScreenOn, state) {
                val keep = settings.keepScreenOn && (state is ConnState.Connected || state is ConnState.Connecting)
                if (keep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            RedlineTheme(settings.theme) {
                RedlineRoot(app, onImmersive = ::setDashboardImmersive)
            }
        }
        if (savedInstanceState == null) maybeAutoConnect()
    }

    override fun onStart() {
        super.onStart()
        app.obd.wake() // if Redline is waiting to retry a lost adapter, opening the app is a good moment
        if (app.store.settings.value.checkUpdatesOnLaunch && app.updates.enabled) app.updates.checkIfStale()
    }

    /**
     * Auto-connect on a fresh launch (not on rotation). Skipped for Bluetooth targets until the permission
     * has been granted.
     */
    private fun maybeAutoConnect() {
        val s = app.store.settings.value
        if (!s.autoConnect || app.obd.state.value !is ConnState.Disconnected) return
        val target = ConnectTarget.decode(s.lastTarget) ?: return
        if ((target is ConnectTarget.Classic || target is ConnectTarget.Ble) && !hasBtPermission()) return
        app.obd.connect(target)
    }

    private fun hasBtPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= 31) ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        else true

    /** Dashboard mode hides the status and navigation bars; swipe from an edge to peek. */
    fun setDashboardImmersive(on: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }
}
