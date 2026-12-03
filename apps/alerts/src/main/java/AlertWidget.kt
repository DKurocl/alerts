package ua.olex.alerts

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The home-screen widget: alert state, power now, next outage. It redraws when the poller or a schedule changes, never on a timer of its own. */
class AlertWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000) { manager.updateAppWidget(ids, views(context, AlertSurfaces.current(context))) }
            } finally { result.finish() }
        }
    }

    internal companion object {
        fun views(context: Context, content: SurfaceContent): RemoteViews =
            RemoteViews(context.packageName, R.layout.alert_widget).apply {
                setInt(R.id.widget_root, "setBackgroundResource", when (content.tone) {
                    Tone.ALERT -> R.drawable.widget_alert
                    Tone.PARTIAL -> R.drawable.widget_partial
                    Tone.CALM -> R.drawable.widget_calm
                    Tone.UNKNOWN -> R.drawable.widget_unknown
                })
                val ink = context.getColor(when (content.tone) {
                    Tone.ALERT -> R.color.widget_alert_text
                    Tone.PARTIAL -> R.color.widget_partial_text
                    Tone.CALM -> R.color.widget_calm_text
                    Tone.UNKNOWN -> R.color.widget_unknown_text
                })
                for (id in listOf(R.id.widget_state, R.id.widget_power, R.id.widget_next)) setTextColor(id, ink)
                setTextViewText(R.id.widget_state, content.state)
                setTextViewText(R.id.widget_power, content.power)
                setTextViewText(R.id.widget_next, listOf(content.next, content.checked).filter { it.isNotBlank() }.joinToString("\n"))
                setContentDescription(R.id.widget_root, content.description)
                setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
    }
}
