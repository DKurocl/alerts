package ua.olex.alerts

import android.content.Context
import ua.olex.alerts.model.Gazetteer
import ua.olex.alerts.model.Place

/** The settlement list (assets/places.txt), parsed once. */
internal object Places {
    @Volatile private var cached: Gazetteer? = null

    fun get(context: Context): Gazetteer = cached ?: synchronized(this) {
        cached ?: Gazetteer(context.assets.open("places.txt").bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.map { l -> val f = l.split('|'); Place(f[2], f[0].toDouble(), f[1].toDouble(), f.getOrNull(3)) }.toList()
        }).also { cached = it }
    }
}
