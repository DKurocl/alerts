package ua.olex.alerts

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.SizeF
import androidx.core.content.edit
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The home-screen widget: alert state, power now, next outage. It redraws when the poller or a schedule changes, never on a timer of its own.
 * Two layouts, as the launcher asks for them by size: a full card, and one row when the widget is one cell high. The launcher rounds the
 * root (`@android:id/background`) itself; the colours are fixed pairs, never a grey that depends on the wallpaper.
 */
class AlertWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000) { manager.updateAppWidget(ids, sized(context, AlertSurfaces.current(context))) }
            } finally { result.finish() }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) = onUpdate(context, manager, intArrayOf(id))

    internal companion object {
        /** One answer per size: the launcher picks the largest layout that fits the cell it has. */
        fun sized(context: Context, content: SurfaceContent): RemoteViews =
            RemoteViews(mapOf(SizeF(110f, 40f) to views(context, content, compact = true), SizeF(180f, 100f) to views(context, content)))

        fun views(context: Context, content: SurfaceContent, compact: Boolean = false): RemoteViews =
            RemoteViews(context.packageName, if (compact) R.layout.alert_widget_compact else R.layout.alert_widget).apply {
                val root = android.R.id.background
                setInt(root, "setBackgroundResource", when (content.tone) {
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
                setImageViewResource(R.id.widget_icon, when (content.tone) {
                    Tone.ALERT -> R.drawable.ic_widget_alert
                    Tone.PARTIAL -> R.drawable.ic_widget_partial
                    Tone.CALM -> R.drawable.ic_widget_calm
                    Tone.UNKNOWN -> R.drawable.ic_widget_unknown
                })
                setInt(R.id.widget_icon, "setColorFilter", ink)
                setColorStateList(R.id.widget_icon, "setBackgroundTintList", ColorStateList.valueOf(Color.argb(0x26, Color.red(ink), Color.green(ink), Color.blue(ink))))
                val lines = if (compact) listOf(R.id.widget_state, R.id.widget_power) else listOf(R.id.widget_state, R.id.widget_power, R.id.widget_next)
                for (id in lines) setTextColor(id, ink)
                setTextViewText(R.id.widget_state, content.state)
                setTextViewText(R.id.widget_power, if (compact) content.compactDetail else content.power)
                if (!compact) setTextViewText(R.id.widget_next, listOf(content.checked, content.next).filter { it.isNotBlank() }.joinToString(" · "))
                setContentDescription(root, content.description)
                setOnClickPendingIntent(root, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }

        /**
         * The picture the widget picker shows: the real layout filled with an example, so the picker is the widget and not a stand-in. Asked once
         * per app version (the system limits how often a preview may be set).
         */
        fun publishPreview(context: Context) {
            val prefs = context.getSharedPreferences("widget_preview", Context.MODE_PRIVATE)
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0L)
            if (prefs.getLong("version", -1L) == version) return
            val example = SurfaceContent(Tone.CALM, "No alert", "Power on", "Next outage 18:00-20:00", "", "Off 18:00")
            val manager = AppWidgetManager.getInstance(context)
            val ok = runCatching {
                manager.setWidgetPreview(ComponentName(context, AlertWidget::class.java), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN or AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD, sized(context, example))
            }.getOrDefault(false)
            if (ok) prefs.edit { putLong("version", version) }
        }
    }
}

