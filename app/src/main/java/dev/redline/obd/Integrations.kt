/* Sharing live values outside the app: the broadcast for Tasker and similar apps, HTTP upload, and the widget refresh. */
package dev.redline.obd

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.widget.RemoteViews
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.UnitFormatter
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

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

    /** Start both loops. They run for as long as the app does, and do nothing while their setting is off. */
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
        val open = PendingIntent.getActivity(app, 1, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        rv.setOnClickPendingIntent(R.id.widget_root, open)
        mgr.updateAppWidget(ids, rv)
    }
}
