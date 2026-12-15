package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeysTest {
    private fun k(s: String) = Keys.parse(s)?.toString()

    @Test fun camelotForms() {
        assertEquals("8A", k("8A"))
        assertEquals("8A", k("08A"))
        assertEquals("12B", k("12b"))
        assertEquals("1A", k(" 1A "))
    }

    @Test fun openKeyForms() {
        assertEquals("8B", k("1d"))
        assertEquals("8A", k("1m"))
        assertEquals("1B", k("6d"))
        assertEquals("1A", k("6m"))
    }

    @Test fun musicalForms() {
        // rekordbox / Serato / Traktor spellings
        assertEquals("8A", k("Am"))
        assertEquals("8A", k("A min"))
        assertEquals("8A", k("A minor"))
        assertEquals("8B", k("C"))
        assertEquals("8B", k("C major"))
        assertEquals("8B", k("Cmaj"))
        assertEquals("8B", k("CM"))
        assertEquals("11A", k("F#m"))
        assertEquals("11A", k("Gbm"))
        assertEquals("11A", k("G\u266Dm"))
        assertEquals("6B", k("Bb"))
        assertEquals("6B", k("A#"))
        assertEquals("3A", k("Bbm"))
        assertEquals("5A", k("Cm"))
        assertEquals("9B", k("G"))
        assertEquals("1B", k("B"))
        assertEquals("1A", k("Abm"))
        assertEquals("2B", k("F#"))
    }

    @Test fun junkIsNull() {
        assertNull(Keys.parse(""))
        assertNull(Keys.parse("13A"))
        assertNull(Keys.parse("0A"))
        assertNull(Keys.parse("hello"))
        assertNull(Keys.parse("H"))
    }

    @Test fun compatibility() {
        val a = Keys.parse("8A")!!
        for (s in listOf("7A", "8A", "9A", "8B")) assertEquals(s, KeyMatch.FULL, Keys.match(a, Keys.parse(s)!!))
        for (s in listOf("10A", "6A")) assertEquals(s, KeyMatch.WEAK, Keys.match(a, Keys.parse(s)!!))
        for (s in listOf("9B", "7B", "3A", "11B")) assertEquals(s, KeyMatch.NONE, Keys.match(a, Keys.parse(s)!!))
        // wraps around the wheel
        assertEquals(KeyMatch.FULL, Keys.match(Keys.parse("12A")!!, Keys.parse("1A")!!))
        assertEquals(KeyMatch.FULL, Keys.match(Keys.parse("1B")!!, Keys.parse("12B")!!))
    }

    @Test fun pitchShift() {
        assertEquals(0, Keys.semitones(1.05))
        assertEquals(1, Keys.semitones(1.06))
        assertEquals(-1, Keys.semitones(0.94))
        assertEquals("3A", Keys.shift(Keys.parse("8A")!!, 1).toString())
        assertEquals("1A", Keys.shift(Keys.parse("8A")!!, -1).toString())
        assertEquals("8A", Keys.shift(Keys.parse("8A")!!, 12).toString())
    }

    @Test fun names() {
        assertEquals("Am", Keys.musicalName(Keys.parse("8A")!!))
        assertEquals("C", Keys.musicalName(Keys.parse("8B")!!))
        assertEquals("F#m", Keys.musicalName(Keys.parse("11A")!!))
        assertEquals("Bb", Keys.musicalName(Keys.parse("6B")!!))
        assertEquals("8A", Keys.display("Am", true))
        assertEquals("Am", Keys.display("08A", false))
        assertEquals("weird", Keys.display("weird", true))
    }
}
