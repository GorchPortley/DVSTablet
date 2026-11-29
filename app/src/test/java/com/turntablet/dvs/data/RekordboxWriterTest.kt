package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Round trips: what [RekordboxPdbWriter] and [RekordboxAnlzWriter] write must
 * read back through [RekordboxPdb] and [RekordboxAnlz] unchanged.
 */
class RekordboxWriterTest {

    private fun track(id: Int, title: String, artist: String = "Artist $id", album: String = "Album", key: String = "8A") =
        RekordboxPdbWriter.Track(
            id = id,
            title = title,
            artist = artist,
            album = album,
            genre = "Techno",
            key = key,
            bpm = 123.45 + id,
            duration = 300 + id,
            sampleRate = 44100,
            bitrate = 320,
            fileSize = 12_000_000L + id,
            fileType = RekordboxPdbWriter.FILE_MP3,
            filePath = "/Contents/$artist/$album/$title.mp3",
            analyzePath = "/PIONEER/USBANLZ/P00${id % 10}/0000000$id/ANLZ0000.DAT",
            dateAdded = "2026-11-29",
        )

    @Test
    fun strings_roundTripInEveryEncoding() {
        for (s in listOf("", "Hello", "A".repeat(126), "B".repeat(127), "C".repeat(300), "Café", "テスト")) {
            assertEquals(s, RekordboxPdb.readString(RekordboxPdbWriter.encodeString(s), 0))
        }
    }

    @Test
    fun tracks_roundTrip() {
        val tracks = listOf(
            track(1, "First"),
            track(2, "Zwei", artist = "Ünïcödé Artist", album = "Long ".repeat(40), key = "Fm"),
            track(3, "Third", artist = "Artist 1"),
        )
        val pdb = RekordboxPdbWriter.write(tracks, emptyList())
        val back = RekordboxPdb.parse(pdb).sortedBy { it.id }
        assertEquals(tracks.size, back.size)
        for ((w, r) in tracks.zip(back)) {
            assertEquals(w.id, r.id)
            assertEquals(w.title, r.title)
            assertEquals(w.artist, r.artist)
            assertEquals(w.album, r.album)
            assertEquals(w.genre, r.genre)
            assertEquals(w.key, r.key)
            assertEquals(w.bpm, r.bpm, 0.005)
            assertEquals(w.duration, r.duration)
            assertEquals(w.sampleRate, r.sampleRate)
            assertEquals(w.filePath, r.filePath)
            assertEquals(w.analyzePath, r.analyzePath)
        }
    }

    @Test
    fun manyTracks_spanSeveralPagesAndGroups() {
        val tracks = (1..700).map { track(it, "Track number $it with a fairly long title") }
        val pdb = RekordboxPdbWriter.write(tracks, listOf(RekordboxPdbWriter.Playlist(1, "All", tracks.map { it.id })))
        assertEquals(0, pdb.size % RekordboxPdbWriter.PAGE)
        val back = RekordboxPdb.parse(pdb)
        assertEquals(700, back.size)
        assertEquals(tracks.map { it.title }.toSet(), back.map { it.title }.toSet())
        val entries = RekordboxPdb.parsePlaylistEntries(pdb)[1]!!.sortedBy { it.first }.map { it.second }
        assertEquals(tracks.map { it.id }, entries)
        // A second opinion from tools/measure/pdbcheck.py reads this file.
        val out = File("build/rekordbox-writer-test")
        out.mkdirs()
        File(out, "export.pdb").writeBytes(pdb)
        File(out, "ANLZ0000.DAT").writeBytes(
            RekordboxAnlzWriter.writeDat(tracks[0].filePath, RekordboxAnlzWriter.beatGrid(124.0, 0.3, 30.0)),
        )
    }

    @Test
    fun playlists_roundTripInOrder() {
        val tracks = (1..5).map { track(it, "T$it") }
        val lists = listOf(
            RekordboxPdbWriter.Playlist(1, "Warm up", listOf(3, 1, 2)),
            RekordboxPdbWriter.Playlist(2, "Peak – time", listOf(5, 4, 5)),
        )
        val pdb = RekordboxPdbWriter.write(tracks, lists)
        val tree = RekordboxPdb.parsePlaylistTree(pdb)
        assertEquals(listOf("Warm up", "Peak – time"), tree.map { it.name })
        assertEquals(listOf(1, 2), tree.map { it.id })
        assertTrue(tree.none { it.isFolder })
        val entries = RekordboxPdb.parsePlaylistEntries(pdb)
        assertEquals(listOf(3, 1, 2), entries[1]!!.sortedBy { it.first }.map { it.second })
        assertEquals(listOf(5, 4, 5), entries[2]!!.sortedBy { it.first }.map { it.second })
    }

    @Test
    fun emptyDatabase_hasAllTwentyTablesAndParses() {
        val pdb = RekordboxPdbWriter.write(emptyList(), emptyList())
        val u4 = { p: Int -> (pdb[p].toInt() and 0xff) or ((pdb[p + 1].toInt() and 0xff) shl 8) or
            ((pdb[p + 2].toInt() and 0xff) shl 16) or ((pdb[p + 3].toInt() and 0xff) shl 24) }
        assertEquals(4096, u4(4))
        assertEquals(20, u4(8))
        assertEquals((0 until 20).toList(), (0 until 20).map { u4(0x1c + it * 16) })
        assertTrue(RekordboxPdb.parse(pdb).isEmpty())
        assertTrue(RekordboxPdb.parsePlaylistTree(pdb).isEmpty())
    }

    @Test
    fun beatGrid_roundTripsThroughTheDat() {
        val bpm = 124.0
        val firstBeat = 0.87  // more than one beat in: beats before it are numbered back from 1
        val beats = RekordboxAnlzWriter.beatGrid(bpm, firstBeat, 240.0)
        val dat = RekordboxAnlzWriter.writeDat("/Contents/A/B/x.mp3", beats)
        val a = RekordboxAnlz.parse(dat)
        assertEquals(beats.size, a.beats.size)
        assertTrue(a.beats.first().time >= 0.0 && a.beats.first().time < 60.0 / bpm)
        assertEquals(240.0, a.beats.last().time + 60.0 / bpm, 60.0 / bpm)
        assertEquals(bpm, a.gridBpm(), 0.001)
        assertEquals(firstBeat, a.firstBeat(bpm), 0.001)
        assertEquals(4, a.beats.first().beatNumber)  // 0.87 - 0.484 = 0.386 is beat 4 of the previous bar
        // A grid anchored past the first bar folds back into it, as the app stores it.
        val late = RekordboxAnlz.parse(
            RekordboxAnlzWriter.writeDat("/x.mp3", RekordboxAnlzWriter.beatGrid(128.0, 0.2, 60.0)),
        )
        assertEquals(0.2, late.firstBeat(128.0), 0.001)
    }

    @Test
    fun dat_headerAndPathAreWellFormed() {
        val dat = RekordboxAnlzWriter.writeDat("/Contents/Ä/x.mp3", emptyList())
        assertEquals("PMAI", String(dat, 0, 4, Charsets.US_ASCII))
        val lenFile = ((dat[8].toInt() and 0xff) shl 24) or ((dat[9].toInt() and 0xff) shl 16) or
            ((dat[10].toInt() and 0xff) shl 8) or (dat[11].toInt() and 0xff)
        assertEquals(dat.size, lenFile)
        assertEquals("PPTH", String(dat, 0x1c, 4, Charsets.US_ASCII))
        val path = "/Contents/Ä/x.mp3\u0000".toByteArray(Charsets.UTF_16BE)
        assertEquals(String(path, Charsets.UTF_16BE), String(dat, 0x1c + 0x10, path.size, Charsets.UTF_16BE))
        assertTrue(RekordboxAnlz.parse(dat).beats.isEmpty())
    }
}
