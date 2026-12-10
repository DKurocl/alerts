package ua.olex.alerts

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import java.io.DataInputStream
import java.io.InputStream

internal class Hromada(val name: String, val outline: Path, val bounds: Rect)

internal fun readHromadas(stream: InputStream): List<Hromada> = DataInputStream(stream.buffered()).use { data ->
    List(data.readInt()) {
        val name = data.readUTF()
        val path = Path()
        repeat(data.readUnsignedShort()) {
            val points = data.readInt()
            repeat(points) { index ->
                val x = data.readShort().toFloat()
                val y = data.readShort().toFloat()
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        Hromada(name, path, path.getBounds())
    }
}
