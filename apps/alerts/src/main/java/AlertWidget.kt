package ua.olex.alerts

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import android.window.SplashScreen
import androidx.core.content.edit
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
        const val FROM_WIDGET = "ua.olex.alerts.extra.FROM_WIDGET"
        fun openIntent(context: Context, tab: Tab): Intent =
            Intent(context, MainActivity::class.java).putExtra("tab", tab.name).putExtra(FROM_WIDGET, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        // The launcher may otherwise choose a solid starting window until the first activity frame.
        fun openFromWidget(context: Context, tab: Tab): PendingIntent {
            val options = ActivityOptions.makeBasic().setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_ICON)
            return PendingIntent.getActivity(context, if (tab == Tab.MAP) 212 else 213, openIntent(context, tab),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, options.toBundle())
        }

        /** One answer per size: the launcher picks the largest layout that fits the cell it has. */
        fun sized(context: Context, content: SurfaceContent): RemoteViews =
            RemoteViews(mapOf(
                SizeF(110f, 40f) to views(context, content, compact = true, narrow = true),
                SizeF(180f, 56f) to views(context, content, compact = true),
                SizeF(180f, 100f) to views(context, content),
            ))

        // 1x1 varies from a small square to a tall rectangle on a Pixel launcher.
        fun singleViews(context: Context, content: SurfaceContent): RemoteViews {
            val artwork = homeAlertSymbol(context, content)
            return RemoteViews(mapOf(
                SizeF(40f, 40f) to views(context, content, single = true, tiny = true, artwork = artwork),
                SizeF(54f, 54f) to views(context, content, single = true, artwork = artwork),
                SizeF(54f, 72f) to views(context, content, single = true, tall = true, shortCell = true, artwork = artwork),
                SizeF(54f, 84f) to views(context, content, single = true, tall = true, artwork = artwork),
                SizeF(62f, 96f) to views(context, content, single = true, tall = true, roomy = true, artwork = artwork),
            ))
        }

        fun views(context: Context, content: SurfaceContent, compact: Boolean = false, narrow: Boolean = false,
            single: Boolean = false, tall: Boolean = false, tiny: Boolean = false, roomy: Boolean = false, shortCell: Boolean = false,
            artwork: android.graphics.Bitmap? = null): RemoteViews =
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
                val ink = when (content.tone) {
                    Tone.ALERT -> R.color.widget_alert_text
                    Tone.PARTIAL, Tone.YELLOW -> R.color.widget_partial_text
                    Tone.CALM -> R.color.widget_calm_text
                    Tone.UNKNOWN -> R.color.widget_unknown_text
                }
                if (!single) setImageViewResource(R.id.widget_icon, when (content.tone) {
                    Tone.ALERT, Tone.YELLOW -> R.drawable.ic_widget_alert
                    Tone.PARTIAL -> R.drawable.ic_widget_partial
                    Tone.CALM -> R.drawable.ic_widget_calm
                    Tone.UNKNOWN -> R.drawable.ic_widget_unknown
                })
                setOnClickPendingIntent(root, openFromWidget(context, Tab.NOW))
                if (single) {
                    val dp = android.util.TypedValue.COMPLEX_UNIT_DIP
                    // Local warning colour and glyph already identify the level. Reserve the
                    // single text line for a known start time and keep the full reading in TalkBack.
                    val local = content.tone.localAlert
                    val timeOnly = local && !tiny && content.alertSince != null
                    val detail = content.detailLine()?.takeIf { tall && !local }
                    val power = detail != null && content.tone == Tone.CALM
                    val text = when {
                        timeOnly -> content.alertSince
                        tiny || local || power -> null
                        else -> content.singleLabel
                    }
                    val surface = when (content.tone) {
                        Tone.ALERT -> R.color.single_alert_surface
                        Tone.YELLOW -> R.color.single_yellow_surface
                        else -> R.color.single_surface
                    }
                    // Resolve resource IDs in the launcher when it reapplies the same RemoteViews.
                    // A theme switch needs no new alert snapshot or running provider.
                    setColorStateList(root, "setBackgroundTintList", surface)
                    // A launcher can reapply actions to the previous cell. Always reset both text colours.
                    val label = when (content.tone) {
                        Tone.YELLOW -> R.color.single_yellow_label
                        Tone.ALERT -> R.color.single_alert_label
                        else -> R.color.single_label
                    }
                    val time = when (content.tone) {
                        Tone.YELLOW -> R.color.single_yellow
                        Tone.ALERT -> R.color.single_red
                        else -> R.color.single_time
                    }
                    setColor(R.id.widget_state, "setTextColor", label)
                    setColor(R.id.widget_since, "setTextColor", time)
                    val diameter = when {
                        tiny -> 26f
                        text == null && !power -> if (roomy) 48f else if (tall) 42f else 36f
                        timeOnly || power -> when {
                            roomy -> 44f
                            shortCell -> 30f
                            tall -> 36f
                            else -> 24f
                        }
                        roomy -> if (detail != null) 36f else 42f
                        shortCell -> if (detail != null) 24f else 30f
                        tall -> if (detail != null) 30f else 36f
                        else -> 22f
                    }
                    setViewLayoutWidth(R.id.widget_icon, diameter, dp)
                    setViewLayoutHeight(R.id.widget_icon, diameter, dp)
                    setImageViewBitmap(R.id.widget_icon, artwork ?: homeAlertSymbol(context, content))
                    setColor(R.id.widget_icon, "setColorFilter", content.symbolColor)
                    val labelHeight = when {
                        timeOnly && roomy -> 21f
                        tall && !shortCell -> 18f
                        else -> 15f
                    }
                    setViewLayoutHeight(R.id.widget_state, labelHeight, dp)
                    setViewLayoutHeight(R.id.widget_detail, if (power && roomy) 19f else if (roomy) 16f else 14f, dp)
                    setViewLayoutMargin(R.id.widget_detail, RemoteViews.MARGIN_TOP, if (power) 4f else 0f, dp)
                    setViewLayoutWidth(R.id.widget_bolt, if (roomy) 12f else 9f, dp)
                    setViewLayoutMargin(R.id.widget_state, RemoteViews.MARGIN_TOP, if (roomy) 4f else if (tall) 2f else 0f, dp)
                    // Small square cells are nearly circular. Keep the label inside the lower arc.
                    val inset = ((if (tall) 4 else if (tiny) 6 else 8) * context.resources.displayMetrics.density).toInt()
                    setViewPadding(root, inset, 0, inset, 0)
                    val visible = android.view.View.VISIBLE
                    val gone = android.view.View.GONE
                    setTextViewText(R.id.widget_state, text.orEmpty())
                    setViewVisibility(R.id.widget_state, if (text != null) visible else gone)
                    setViewVisibility(R.id.widget_detail, if (detail != null) visible else gone)
                    setViewVisibility(R.id.widget_bolt, if (power) visible else gone)
                    if (power) {
                        setImageViewBitmap(R.id.widget_bolt,
                            widgetSymbol(context, ua.olex.family.Glyph.BOLT, R.color.single_time, 12, filled = true))
                        setColor(R.id.widget_bolt, "setColorFilter", R.color.single_time)
                    }
                    setTextViewText(R.id.widget_since, detail.orEmpty())
                    setContentDescription(root, content.singleDescription)
                    return@apply
                }
                setColor(R.id.widget_icon, "setColorFilter", ink)
                setColorStateList(R.id.widget_icon, "setBackgroundTintList", when (content.tone) {
                    Tone.ALERT -> R.color.widget_alert_disc
                    Tone.PARTIAL, Tone.YELLOW -> R.color.widget_partial_disc
                    Tone.CALM -> R.color.widget_calm_disc
                    Tone.UNKNOWN -> R.color.widget_unknown_disc
                })
                val lines = if (compact) listOf(R.id.widget_state, R.id.widget_power) else listOf(R.id.widget_state, R.id.widget_power, R.id.widget_next)
                for (id in lines) setColor(id, "setTextColor", ink)
                if (compact) {
                    setViewVisibility(R.id.widget_icon, if (narrow) android.view.View.GONE else android.view.View.VISIBLE)
                    val dp = context.resources.displayMetrics.density
                    if (narrow) setViewPadding(root, (6 * dp).toInt(), (2 * dp).toInt(), (14 * dp).toInt(), (2 * dp).toInt())
                    else setViewPadding(root, (12 * dp).toInt(), (5 * dp).toInt(), (12 * dp).toInt(), (5 * dp).toInt())
                }
                val title = when {
                    narrow && content.checked.isNotEmpty() -> "Out of date"
                    else -> content.widgetTitle
                }
                setTextViewText(R.id.widget_state, title)
                setTextViewText(R.id.widget_power, when {
                    narrow && content.checked.isNotEmpty() -> content.lastRead ?: "Tap to refresh"
                    narrow -> content.tileSubtitle
                    compact -> content.compactDetail
                    content.checked.isNotEmpty() && content.nextStart != null -> content.nextStart
                    else -> content.power
                })
                if (!compact) {
                    setTextViewText(R.id.widget_next, content.widgetFooter)
                    setViewVisibility(R.id.widget_next, if (content.widgetFooter.isBlank()) android.view.View.GONE else android.view.View.VISIBLE)
                }
                setContentDescription(root, content.description)
            }

        /**
         * The picture the widget picker shows: the real layout filled with an example, so the picker is the widget and not a stand-in. Asked once
         * per app version (the system limits how often a preview may be set).
         */
        fun publishPreview(context: Context) {
            val prefs = context.getSharedPreferences("widget_preview", Context.MODE_PRIVATE)
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0L)
            val example = SurfaceContent(Tone.CALM, "No alert", "No planned outage now", "Next planned 18:00-20:00", "", "Planned 18:00", singlePower = WidgetPower("18:00", ending = false))
            val manager = AppWidgetManager.getInstance(context)
            fun publish(key: String, provider: Class<out AppWidgetProvider>, preview: () -> RemoteViews) {
                if (prefs.getLong(key, -1L) == version) return
                val ok = runCatching {
                    manager.setWidgetPreview(ComponentName(context, provider),
                        if (CivilMapWidget::class.java.isAssignableFrom(provider)) AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
                        else AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN or AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD, preview())
                }.getOrDefault(false)
                if (ok) prefs.edit { putLong(key, version) }
            }
            publish("version", AlertWidget::class.java) { sized(context, example) }
            publish("single", SmallAlertWidget::class.java) { views(context, example, single = true, tall = true, roomy = true) }
            // Only read the outlines if a map preview is missing for this version.
            val map by lazy { CivilMapGeometry.outlines(context.assets) }
            publish("country", CivilMapWidget::class.java) { CivilMapWidget.preview(context, map, local = false) }
            publish("home", HomeMapWidget::class.java) { CivilMapWidget.preview(context, map, local = true) }
        }
    }
}

