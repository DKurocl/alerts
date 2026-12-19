package ua.olex.alerts

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.UkraineMap
import java.time.Instant

class HomeMapWidget : CivilMapWidget()

open class CivilMapWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { update(context, force = true) } finally { pending.finish() }
        }
    }

    companion object {
        private val lock = Mutex()
        private var geometry: UkraineMap? = null
        private var previous: AirSnapshot? = null
        private var previousTheme = -1

        suspend fun update(context: Context, force: Boolean = false) = lock.withLock {
            val manager = AppWidgetManager.getInstance(context)
            val country = manager.getAppWidgetIds(ComponentName(context, CivilMapWidget::class.java))
            val home = manager.getAppWidgetIds(ComponentName(context, HomeMapWidget::class.java))
            if (country.isEmpty() && home.isEmpty()) return@withLock
            val air = AlertsRepository.Provider.get(context).currentAir.first()
            val key = air?.copy(checkedAt = Instant.EPOCH)
            val theme = context.resources.configuration.uiMode
            if (!force && key == previous && theme == previousTheme) return@withLock
            val map = geometry ?: context.assets.open("map.txt").bufferedReader().use {
                UkraineMap.parse(it.readText())
            }.also { geometry = it }
            for ((local, ids) in listOf(false to country, true to home)) {
                if (ids.isEmpty()) continue
                manager.updateAppWidget(ids, views(context, map, air, local))
            }
            previous = key
            previousTheme = theme
        }

        /** A neutral outline for the picker. No location settings, feed or simulated alerts. */
        internal fun preview(context: Context, map: UkraineMap, local: Boolean): RemoteViews {
            val outline = AirSnapshot(map.oblasts.associate { it.uid to AirAlertState.NO_ALERT_REPORTED }, Instant.EPOCH, emptyMap())
            return views(context, map, outline, local).apply {
                setTextViewText(R.id.map_time, "Preview")
                setContentDescription(R.id.map_picture, context.getString(if (local) R.string.home_map_widget else R.string.country_map_widget))
            }
        }

        internal fun views(context: Context, map: UkraineMap, air: AirSnapshot?, local: Boolean): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.civil_map_widget)
            val scheme = SharePalette.of(context).scheme
            views.setInt(android.R.id.background, "setBackgroundColor", scheme.surfaceContainer.toArgb())
            views.setTextColor(R.id.map_title, scheme.onSurface.toArgb())
            views.setTextColor(R.id.map_time, scheme.onSurfaceVariant.toArgb())
            val title = if (local) "Khmelnytskyi oblast" else "Ukraine"
            views.setTextViewText(R.id.map_title, title)
            val caption = if (air == null) "No alert data yet" else {
                "Snapshot " + air.checkedAt.dayClock()
            }
            views.setTextViewText(R.id.map_time, caption)
            views.setImageViewBitmap(R.id.map_picture, air?.let { draw(context, map, it, local) })
            views.setContentDescription(R.id.map_picture, if (air == null) caption else if (local)
                look(air.states[HOME_OBLAST] ?: AirAlertState.UNKNOWN).headline else
                "${air.states.values.count { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }} oblasts reporting an alert")
            views.setOnClickPendingIntent(android.R.id.background, AlertWidget.openFromWidget(context, Tab.MAP))
            return views
        }

        private fun draw(context: Context, map: UkraineMap, air: AirSnapshot, local: Boolean): Bitmap {
            val shapes = if (local) UkraineMap(map.width, map.height, map.oblasts.filter { it.uid == HOME_OBLAST },
                map.raions.filter { it.uid == HOME_OBLAST }) else map
            val card = mapCard(shapes, air, air.checkedAt)
            val minX = card.shapes.minOf { it.xs.min() }
            val maxX = card.shapes.maxOf { it.xs.max() }
            val minY = card.shapes.minOf { it.ys.min() }
            val maxY = card.shapes.maxOf { it.ys.max() }
            val scale = minOf(440f / (maxX - minX), 260f / (maxY - minY))
            val bitmap = createBitmap(448, 268)
            val canvas = Canvas(bitmap)
            val colors = MapColors(SharePalette.of(context).scheme)
            canvas.drawColor(colors.water.toArgb())
            canvas.translate((448 - (maxX-minX)*scale)/2, (268 - (maxY-minY)*scale)/2)
            canvas.scale(scale, scale)
            canvas.translate(-minX.toFloat(), -minY.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (shape in card.shapes) {
                val path = Path().apply {
                    moveTo(shape.xs[0].toFloat(), shape.ys[0].toFloat())
                    for (index in 1 until shape.xs.size) lineTo(shape.xs[index].toFloat(), shape.ys[index].toFloat())
                    close()
                }
                paint.style = Paint.Style.FILL
                paint.color = when (shape.state) {
                    AirAlertState.ACTIVE -> colors.alertFill(shape.level)
                    AirAlertState.PARTIAL -> androidx.compose.ui.graphics.lerp(colors.land, colors.alertFill(shape.level), 0.55f)
                    AirAlertState.UNKNOWN -> colors.unknown
                    AirAlertState.NO_ALERT_REPORTED -> colors.land
                }.toArgb()
                canvas.drawPath(path, paint)
                paint.color = colors.oblastLine.toArgb()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (if (shape.raion) 0.4f else 1f) / scale
                canvas.drawPath(path, paint)
            }
            return bitmap
        }
    }
}
