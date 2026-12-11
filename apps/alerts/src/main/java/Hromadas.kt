package ua.olex.alerts

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream

internal class Hromada(val name: String, val outline: Path, val bounds: Rect)

/** Every hromada as rings of the map's points, read from the shared borders of hromadas.bin (scripts/hromada_arcs.py). */
internal fun readHromadaRings(stream: InputStream): List<Pair<String, List<IntArray>>> = DataInputStream(stream.buffered()).use { data ->
    val magic = ByteArray(4).also(data::readFully)
    if (!magic.contentEquals("HRM2".toByteArray())) throw IOException("hromadas.bin is not in the arc format.")
    fun varint(): Int {
        var value = 0; var shift = 0
        while (true) {
            val byte = data.readUnsignedByte()
            value = value or ((byte and 0x7F) shl shift)
            if (byte < 0x80) return value
            shift += 7
            if (shift > 28) throw IOException("hromadas.bin has a broken number.")
        }
    }
    fun signed(): Int = varint().let { (it ushr 1) xor -(it and 1) }
    var x = 0; var y = 0
    // Each arc as x0, y0, x1, y1 and so on.
    val arcs = List(varint()) { IntArray(varint() * 2).also { arc -> for (i in arc.indices step 2) { x += signed(); y += signed(); arc[i] = x; arc[i + 1] = y } } }
    List(varint()) {
        val name = data.readUTF()
        name to List(varint()) {
            val ring = ArrayList<Int>()
            repeat(varint()) {
                val ref = signed()
                val arc = arcs[if (ref >= 0) ref else ref.inv()]
                val count = arc.size / 2
                // A shared border walked backwards by the second hromada; its first point closes the previous arc.
                for (k in (if (ring.isEmpty()) 0 else 1) until count) {
                    val i = if (ref >= 0) k else count - 1 - k
                    ring += arc[i * 2]; ring += arc[i * 2 + 1]
                }
            }
            ring.toIntArray().copyOf(ring.size - 2)
        }
    }
}

internal fun readHromadas(stream: InputStream): List<Hromada> = readHromadaRings(stream).map { (name, rings) ->
    val path = Path()
    for (ring in rings) {
        path.moveTo(ring[0].toFloat(), ring[1].toFloat())
        for (i in 2 until ring.size step 2) path.lineTo(ring[i].toFloat(), ring[i + 1].toFloat())
        path.close()
    }
    Hromada(name, path, path.getBounds())
}
