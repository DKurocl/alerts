package ua.olex.alerts

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    @Test fun aMidToneIsPushedUntilItReads() {
        val ground = Color(0xFF3B5778)
        val text = Color(0xFF8FA6C4)
        assertTrue(contrastRatio(text, ground) < 7f)
        assertTrue(contrastRatio(text.withContrast(ground, 7f), ground) >= 7f)
    }

    @Test fun aColourThatAlreadyReadsIsLeftAlone() {
        assertEquals(Color.White, Color.White.withContrast(Color(0xFF101820), 7f))
    }

    @Test fun onALightGroundTheColourGoesDarker() {
        val ground = Color(0xFFDDE6F5)
        val pushed = Color(0xFF8FA6C4).withContrast(ground, 4.5f)
        assertTrue(contrastRatio(pushed, ground) >= 4.5f)
        assertTrue(pushed.red < 0x8F / 255f)
    }
}
