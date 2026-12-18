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
 * The launcher picks a layout for the cell. The 1x1 surface follows the system palette,
 * with fixed, contrasting status colours inside the icon.
 */
class SmallAlertWidget : AlertWidget()

open class AlertWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000) {
                    val content = AlertSurfaces.current(context)
                    val single = this@AlertWidget is SmallAlertWidget
                    manager.updateAppWidget(ids, if (single) singleViews(context, content) else sized(context, content))
                }
            } finally { result.finish() }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) = onUpdate(context, manager, intArrayOf(id))

    internal companion object {
        /** One answer per size: the launcher picks the largest layout that fits the cell it has. */
        fun sized(context: Context, content: SurfaceContent): RemoteViews =
            RemoteViews(mapOf(
                SizeF(110f, 40f) to views(context, content, compact = true, narrow = true),
                SizeF(180f, 56f) to views(context, content, compact = true),
                SizeF(180f, 100f) to views(context, content),
            ))

        // 1x1 varies from a small square to a tall rectangle on a Pixel launcher.
        fun singleViews(context: Context, content: SurfaceContent): RemoteViews = RemoteViews(mapOf(
            SizeF(40f, 40f) to views(context, content, single = true, tiny = true),
            SizeF(54f, 54f) to views(context, content, single = true),
            SizeF(54f, 84f) to views(context, content, single = true, tall = true),
        ))

        fun views(context: Context, content: SurfaceContent, compact: Boolean = false, narrow: Boolean = false,
            single: Boolean = false, tall: Boolean = false, tiny: Boolean = false): RemoteViews =
            RemoteViews(context.packageName, when {
                single -> R.layout.alert_widget_single
                compact -> R.layout.alert_widget_compact
                else -> R.layout.alert_widget
            }).apply {
                val root = android.R.id.background
                if (!single) setInt(root, "setBackgroundResource", when (content.tone) {
                    Tone.ALERT -> R.drawable.widget_alert
                    Tone.PARTIAL, Tone.YELLOW -> R.drawable.widget_partial
                    Tone.CALM -> R.drawable.widget_calm
                    Tone.UNKNOWN -> R.drawable.widget_unknown
                })
                val ink = context.getColor(when (content.tone) {
                    Tone.ALERT -> R.color.widget_alert_text
                    Tone.PARTIAL, Tone.YELLOW -> R.color.widget_partial_text
                    Tone.CALM -> R.color.widget_calm_text
                    Tone.UNKNOWN -> R.color.widget_unknown_text
                })
                setImageViewResource(R.id.widget_icon, when (content.tone) {
                    Tone.ALERT, Tone.YELLOW -> R.drawable.ic_widget_alert
                    Tone.PARTIAL -> R.drawable.ic_widget_partial
                    Tone.CALM -> R.drawable.ic_widget_calm
                    Tone.UNKNOWN -> R.drawable.ic_widget_unknown
                })
                setOnClickPendingIntent(root, PendingIntent.getActivity(context, 0,
                    Intent(context, MainActivity::class.java).putExtra("tab", Tab.NOW.name)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                if (single) {
                    val dp = android.util.TypedValue.COMPLEX_UNIT_DIP
                    val diameter = if (tiny) 18f else if (tall) 32f else 24f
                    val inset = (diameter * context.resources.displayMetrics.density * 0.15f).toInt()
                    setViewLayoutWidth(R.id.widget_icon, diameter, dp)
                    setViewLayoutHeight(R.id.widget_icon, diameter, dp)
                    setViewPadding(R.id.widget_icon, inset, inset, inset, inset)
                    setViewLayoutHeight(R.id.widget_state, if (tiny) 11f else if (tall) 16f else 14f, dp)
                    val (fill, glyph) = when (content.tone) {
                        Tone.ALERT -> R.color.single_red to R.color.single_on_red
                        Tone.YELLOW -> R.color.single_yellow to R.color.single_on_yellow
                        Tone.CALM -> R.color.single_calm to R.color.single_on_calm
                        Tone.PARTIAL -> R.color.single_nearby to R.color.single_on_nearby
                        Tone.UNKNOWN -> R.color.widget_unknown_bg to R.color.widget_unknown_text
                    }
                    setColorStateList(R.id.widget_icon, "setBackgroundTintList", ColorStateList.valueOf(context.getColor(fill)))
                    setInt(R.id.widget_icon, "setColorFilter", context.getColor(glyph))
                    setTextViewText(R.id.widget_state, content.singleLabel)
                    val since = content.alertSince?.takeIf { tall && content.tone.localAlert }
                    setViewVisibility(R.id.widget_since, if (since == null) android.view.View.GONE else android.view.View.VISIBLE)
                    setTextViewText(R.id.widget_since, since?.let { "Since $it" }.orEmpty())
                    setContentDescription(root, listOfNotNull(content.state, content.alertSince?.let { "Since $it" },
                        content.checked.takeIf(String::isNotBlank)).joinToString(". "))
                    return@apply
                }
                setInt(R.id.widget_icon, "setColorFilter", ink)
                setColorStateList(R.id.widget_icon, "setBackgroundTintList", ColorStateList.valueOf(Color.argb(0x26, Color.red(ink), Color.green(ink), Color.blue(ink))))
                val lines = if (compact) listOf(R.id.widget_state, R.id.widget_power) else listOf(R.id.widget_state, R.id.widget_power, R.id.widget_next)
                for (id in lines) setTextColor(id, ink)
                if (narrow) {
                    setViewVisibility(R.id.widget_icon, android.view.View.GONE)
                    val dp = context.resources.displayMetrics.density
                    setViewPadding(root, (6 * dp).toInt(), (2 * dp).toInt(), (14 * dp).toInt(), (2 * dp).toInt())
                }
                val title = when {
                    narrow && content.checked.isNotEmpty() -> "Out of date"
                    else -> content.widgetTitle
                }
                setTextViewText(R.id.widget_state, title)
                setTextViewText(R.id.widget_power, when {
                    narrow && content.checked.isNotEmpty() -> content.checked.removePrefix("Checked ")
                    compact -> content.compactDetail
                    content.checked.isNotEmpty() && content.nextStart != null -> content.nextStart
                    else -> content.power
                })
                if (!compact) setTextViewText(R.id.widget_next, content.widgetFooter)
                setContentDescription(root, content.description)
            }

        /**
         * The picture the widget picker shows: the real layout filled with an example, so the picker is the widget and not a stand-in. Asked once
         * per app version (the system limits how often a preview may be set).
         */
        fun publishPreview(context: Context) {
            val prefs = context.getSharedPreferences("widget_preview", Context.MODE_PRIVATE)
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0L)
            val example = SurfaceContent(Tone.CALM, "No alert", "No planned outage now", "Next planned 18:00-20:00", "", "Planned 18:00")
            val manager = AppWidgetManager.getInstance(context)
            fun publish(key: String, provider: Class<out AlertWidget>, preview: () -> RemoteViews) {
                if (prefs.getLong(key, -1L) == version) return
                val ok = runCatching {
                    manager.setWidgetPreview(ComponentName(context, provider),
                        AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN or AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD, preview())
                }.getOrDefault(false)
                if (ok) prefs.edit { putLong(key, version) }
            }
            publish("version", AlertWidget::class.java) { sized(context, example) }
            publish("single", SmallAlertWidget::class.java) { singleViews(context, example) }
        }
    }
}

