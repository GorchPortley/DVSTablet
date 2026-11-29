package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stick-path rules of [RekordboxExport]; no Android needed. */
class RekordboxExportTest {

    @Test
    fun sanitize_replacesFatIllegalCharactersAndTrailingDots() {
        assertEquals("AC_DC", RekordboxExport.sanitize("AC/DC"))
        assertEquals("What_ _Why_ _a_b_ _c_", RekordboxExport.sanitize("What? \"Why\" <a|b> *c:"))
        assertEquals("Vol. 2", RekordboxExport.sanitize("Vol. 2..."))
        assertEquals("Tail", RekordboxExport.sanitize("  Tail . . "))
        assertEquals("_", RekordboxExport.sanitize("..."))
        assertEquals("Café", RekordboxExport.sanitize("Café"))
        assertEquals(10, RekordboxExport.sanitize("x".repeat(50), 10).length)
    }

    @Test
    fun contentsPath_layoutAndLengthLimit() {
        assertEquals("/Contents/Artist/Album/01 Song.mp3", RekordboxExport.contentsPath("Artist", "Album", "01 Song.mp3"))
        assertEquals("/Contents/Unknown Artist/Unknown Album/x.flac", RekordboxExport.contentsPath("", " ", "x.flac"))
        val long = RekordboxExport.contentsPath("A".repeat(200), "B".repeat(200), "C".repeat(300) + ".mp3")
        assertTrue(long.length <= 240)
        assertTrue(long.endsWith(".mp3"))
    }

    @Test
    fun uniquePath_numbersRepeats() {
        val taken = HashSet<String>()
        assertEquals("/Contents/A/B/x.mp3", RekordboxExport.uniquePath("/Contents/A/B/x.mp3", taken))
        assertEquals("/Contents/A/B/X (2).mp3", RekordboxExport.uniquePath("/Contents/A/B/X.mp3", taken))
        assertEquals("/Contents/A/B/x (3).mp3", RekordboxExport.uniquePath("/Contents/A/B/x.mp3", taken))
    }

    @Test
    fun analyzePath_isStableAndUnique() {
        val taken = HashSet<String>()
        val a = RekordboxExport.analyzePath("/Contents/A/B/x.mp3", taken)
        assertTrue(a, Regex("/PIONEER/USBANLZ/P[0-9A-F]{3}/[0-9A-F]{8}/ANLZ0000\\.DAT").matches(a))
        assertEquals(a, RekordboxExport.analyzePath("/Contents/A/B/x.mp3", HashSet()))
        assertNotEquals(a, RekordboxExport.analyzePath("/Contents/A/B/x.mp3", taken))
    }
}
