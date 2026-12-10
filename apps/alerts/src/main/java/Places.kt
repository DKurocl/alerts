package ua.olex.alerts

import android.content.Context
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Place

/** The settlement list (assets/places.txt), parsed once. */
internal object Places {
    @Volatile private var cached: Gazetteer? = null

    fun get(context: Context): Gazetteer = cached ?: synchronized(this) {
        cached ?: Gazetteer(context.assets.open("places.txt").bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.map(Place::parse).toList()
        }).also { cached = it }
    }
}
