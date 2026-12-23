/* The home-screen widget. Its contents are drawn by Integrations.refreshWidget. */
package dev.redline.obd

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/** Home-screen widget showing three live values (Settings › Automation chooses which). */
class LiveWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        (context.applicationContext as? RedlineApp)?.let { Integrations.renderWidgets(it) }
    }
}
