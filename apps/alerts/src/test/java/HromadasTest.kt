package ua.olex.alerts

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arc packing gives back the very outlines mapshaper made: the figures come from scripts/hromada_arcs.py's own reader. */
class HromadasTest {
    @Test
    fun arcsGiveBackEveryOutline() {
        val hromadas = File("src/main/assets/hromadas.bin").inputStream().use(::readHromadaRings)
        assertEquals(1769, hromadas.size)
        assertEquals("Aromatnenska", hromadas.first().first)
        assertEquals(1881, hromadas.sumOf { it.second.size })
        var points = 0; var xs = 0L; var ys = 0L; var hash = 0L
        for ((_, rings) in hromadas) for (ring in rings) {
            assertTrue("a ring needs three corners: ${ring.size / 2}", ring.size >= 6)
            for (i in ring.indices step 2) {
                val x = ring[i]; val y = ring[i + 1]
                assertTrue("($x, $y) is off the map", x in -10..10010 && y in -10..6672)
                points++; xs += x; ys += y; hash = (hash * 31 + x * 7 + y) and 0xFFFFFFFFL
            }
        }
        assertEquals(93101, points)
        assertEquals(452523189L, xs)
        assertEquals(268466986L, ys)
        assertEquals(1506898965L, hash)
    }
}
