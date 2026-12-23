package dev.redline.obd

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps the process (and the adapter link) alive while connected, so logging continues with the
 * screen off and Android doesn't kill the connection when you switch to navigation.
 *
 * It does no work itself; the connection lives in ObdManager. The service only provides the
 * foreground notification Android requires, declared as connectedDevice (plus location when GPS
 * logging is allowed, so the route keeps recording in the background), and a partial wake lock
 * capped at 6 hours so a forgotten connection can't drain the battery forever.
 */
class ObdService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val label = intent?.getStringExtra(EXTRA_LABEL) ?: "adapter"
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(this, RedlineApp.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Connected to $label")
            .setContentText(if (RedlineApp.instance.obd.recording.value) "Recording this drive" else "Live data")
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        val device = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        val location = if (Build.VERSION.SDK_INT >= 29 && RedlineApp.instance.sensors.hasLocationPermission())
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        // Android refuses the location type when the service starts while the app is in the
        // background (auto-start from the car's Bluetooth), even with the permission granted. Fall
        // back to connectedDevice alone, so the connection is kept alive and only the GPS route is lost.
        val started = (location != 0 && tryForeground(n, device or location)) || tryForeground(n, device)
        if (!started) {
            // Not allowed at all (e.g. missing permission on some OEM builds): carry on without it.
            stopSelf()
            return START_NOT_STICKY
        }
        if (wake == null) {
            wake = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "redline:link").apply { acquire(6 * 60 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    private fun tryForeground(n: Notification, type: Int): Boolean =
        runCatching { ServiceCompat.startForeground(this, 1, n, type) }.isSuccess

    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        super.onDestroy()
    }

    companion object { const val EXTRA_LABEL = "label" }
}
