package ua.olex.alerts

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Quick Settings tile: the alert state and the next outage, read from the cache each time the panel opens. A tap opens the app. */
class AlertTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reading: kotlinx.coroutines.Job? = null

    override fun onStartListening() {
        super.onStartListening()
        // Opening the panel again before the last read ended must not leave two reads racing to draw the tile.
        reading?.cancel()
        reading = scope.launch {
            val content = withContext(Dispatchers.IO) { AlertSurfaces.current(this@AlertTile) }
            val tile = qsTile ?: return@launch
            tile.label = content.widgetTitle
            tile.subtitle = content.tileSubtitle
            tile.contentDescription = content.description
            tile.icon = android.graphics.drawable.Icon.createWithResource(this@AlertTile, when (content.tone) {
                Tone.ALERT, Tone.YELLOW -> R.drawable.ic_widget_alert
                Tone.PARTIAL -> R.drawable.ic_widget_partial
                Tone.CALM -> R.drawable.ic_widget_calm
                Tone.UNKNOWN -> R.drawable.ic_widget_unknown
            })
            tile.state = if (content.tone.localAlert) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
