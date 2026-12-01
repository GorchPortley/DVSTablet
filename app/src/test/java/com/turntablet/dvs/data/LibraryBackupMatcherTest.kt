package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryBackupMatcherTest {
    private fun t(id: Long, uri: String, artist: String, title: String, dur: Double) =
        TrackEntry(id = id, uri = uri, key = "k$id", title = title, artist = artist, duration = dur)

    private val m = LibraryBackup.Matcher(
        listOf(t(1, "content://a", "DS Spy", "Moonlight", 300.0), t(2, "content://b", "Other", "Tune", 200.0)),
    )

    @Test fun uriHit() = assertEquals(2L, m.find("content://b", "x", "y", 1.0)?.id)

    @Test fun artistTitleHitIgnoresCaseAndSpace() =
        assertEquals(1L, m.find("", " ds spy ", "MOONLIGHT ", 301.5)?.id)

    @Test fun noDurationSkipsCheck() = assertEquals(1L, m.find("", "DS Spy", "Moonlight", 0.0)?.id)

    @Test fun durationMismatchMisses() = assertNull(m.find("", "DS Spy", "Moonlight", 310.0))
}
