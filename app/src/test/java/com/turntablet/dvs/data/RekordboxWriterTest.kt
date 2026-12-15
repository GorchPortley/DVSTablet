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
    fun commentRatingColourLabel_roundTrip() {
        val t = track(1, "Tagged").copy(label = "Kompakt", comment = "great opener #peak #warm", rating = 4, color = 3)
        val u = track(2, "Plain").copy(rating = 9, color = 20)
        val back = RekordboxPdb.parse(RekordboxPdbWriter.write(listOf(t, u), emptyList())).sortedBy { it.id }
        assertEquals("Kompakt", back[0].label)
        assertEquals("great opener #peak #warm", back[0].comment)
        assertEquals(4, back[0].rating)
        assertEquals(3, back[0].color)
        assertEquals("", back[1].label)
        assertEquals(5, back[1].rating)
        assertEquals(8, back[1].color)
        assertEquals("#peak #warm", RekordboxImporter.hashTags(back[0].comment))
        assertEquals("", RekordboxImporter.hashTags("no tags here, email a#b"))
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
            RekordboxAnlzWriter.writeDat(
                tracks[0].filePath, RekordboxAnlzWriter.beatGrid(124.0, 0.3, 30.0), cues, waveform(30), 30.0,
            ),
        )
        File(out, "ANLZ0000.EXT").writeBytes(RekordboxAnlzWriter.writeExt(tracks[0].filePath, cues, waveform(30), 30.0))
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

    /**
     * The tag-header constants rekordbox itself writes (checked against a
     * rekordbox 6 ANLZ0000.DAT, 2026-12-15). With 0x00800000/0x00100000 here
     * rekordbox ignored the grid, waveform and cues of a whole export.
     */
    @Test
    fun datHeaders_matchRekordbox() {
        val dat = RekordboxAnlzWriter.writeDat(
            "/Contents/A/B/x.mp3", RekordboxAnlzWriter.beatGrid(124.0, 0.3, 30.0), cues, waveform(30), 30.0,
        )
        fun tag(fourcc: String, nth: Int = 0): Int {
            var o = 0x1c
            var seen = 0
            while (o + 12 <= dat.size) {
                val t = String(dat, o, 4, Charsets.US_ASCII)
                val len = java.nio.ByteBuffer.wrap(dat, o + 8, 4).int
                if (t == fourcc && seen++ == nth) return o
                o += len
            }
            error("no $fourcc")
        }
        fun u4(at: Int) = java.nio.ByteBuffer.wrap(dat, at, 4).int
        assertEquals(0x00080000, u4(tag("PQTZ") + 16))
        assertEquals(0x00010000, u4(tag("PWAV") + 16))
        assertEquals(0x00010000, u4(tag("PWV2") + 16))
        val pcob = tag("PCOB")  // hot cue list comes first
        assertEquals(0x00010000, u4(pcob + 0x18 + 0x14))  // first PCPT's word after status
        // rekordbox rejects a .DAT without PVBR: 0x10 header + 401 zero words.
        val pvbr = tag("PVBR")
        assertEquals(0x10 + 4 * 401, u4(pvbr + 8))
        assertTrue(pvbr < tag("PQTZ"))
    }

    @Test
    fun twoEx_hasThreeBandWaveformsAndPwvc() {
        val ex = RekordboxAnlzWriter.write2ex("/Contents/A/B/x.mp3", waveform(30), 30.0)
        val names = mutableListOf<String>()
        var o = 0x1c
        while (o + 12 <= ex.size) {
            names.add(String(ex, o, 4, Charsets.US_ASCII))
            o += java.nio.ByteBuffer.wrap(ex, o + 8, 4).int
        }
        assertEquals(listOf("PPTH", "PWV7", "PWV6", "PWVC"), names)
        assertEquals(ex.size, java.nio.ByteBuffer.wrap(ex, 8, 4).int)
    }

    private val cues = listOf(
        RekordboxAnlzWriter.Cue(3, 64.123, "Drop"),
        RekordboxAnlzWriter.Cue(1, 0.5),
        RekordboxAnlzWriter.Cue(8, 200.0, "Outro ✓"),
    )

    private fun waveform(seconds: Int): Waveform {
        val rate = 44100
        val bucket = 441  // 100 buckets a second
        val n = seconds * 100
        val data = ByteArray(n * 4) { i -> ((i * 37) % 256).toByte() }
        return Waveform(bucket, rate, data)
    }

    /** fourcc -> (header length, tag length) for every section in an ANLZ file. */
    private fun sections(b: ByteArray): List<Triple<String, Int, Int>> {
        fun u4(p: Int) = ((b[p].toInt() and 0xff) shl 24) or ((b[p + 1].toInt() and 0xff) shl 16) or
            ((b[p + 2].toInt() and 0xff) shl 8) or (b[p + 3].toInt() and 0xff)
        val out = ArrayList<Triple<String, Int, Int>>()
        var pos = u4(4)
        while (pos + 12 <= b.size) {
            out.add(Triple(String(b, pos, 4, Charsets.US_ASCII), u4(pos + 4), u4(pos + 8)))
            pos += u4(pos + 8)
        }
        assertEquals("sections must tile the file exactly", b.size, pos)
        return out
    }

    @Test
    fun hotCues_roundTripThroughDatAndExt() {
        val beats = RekordboxAnlzWriter.beatGrid(128.0, 0.1, 240.0)
        val dat = RekordboxAnlzWriter.writeDat("/Contents/a.mp3", beats, cues, waveform(240), 240.0)
        val ext = RekordboxAnlzWriter.writeExt("/Contents/a.mp3", cues, waveform(240), 240.0)

        val fromDat = RekordboxAnlz.parse(dat)
        assertEquals(beats.size, fromDat.beats.size)
        // Like rekordbox: only hot cues A-C live in the .DAT; D-H are in the .EXT.
        assertEquals(listOf(1, 3), fromDat.cues.map { it.hotCue }.sorted())
        assertEquals(listOf(0.5, 64.123), fromDat.cues.map { it.time }.sorted())
        assertTrue(fromDat.cues.all { it.loopEnd == null })

        val fromExt = RekordboxAnlz.parse(ext)
        assertEquals(listOf(1, 3, 8), fromExt.cues.map { it.hotCue })
        assertEquals(listOf("", "Drop", "Outro ✓"), fromExt.cues.map { it.comment })

        // The importer streams the .EXT cue lists; that path must agree.
        val f = File.createTempFile("anlz", ".EXT")
        try {
            f.writeBytes(ext)
            val streamed = java.io.RandomAccessFile(f, "r").use { RekordboxAnlz.parseCues(it.channel) }
            assertEquals(fromExt.cues, streamed)
        } finally {
            f.delete()
        }
    }

    @Test
    fun waveformSections_haveTheSpecifiedShape() {
        val dat = RekordboxAnlzWriter.writeDat("/a.mp3", emptyList(), emptyList(), waveform(10), 10.0)
        val ext = RekordboxAnlzWriter.writeExt("/a.mp3", emptyList(), waveform(10), 10.0)
        val d = sections(dat).associateBy { it.first }
        assertEquals(listOf("PPTH", "PVBR", "PQTZ", "PWAV", "PWV2", "PCOB", "PCOB"), sections(dat).map { it.first })
        assertEquals(Pair(0x14, 0x14 + 400), d["PWAV"]!!.let { it.second to it.third })
        assertEquals(Pair(0x14, 0x14 + 100), d["PWV2"]!!.let { it.second to it.third })
        val e = sections(ext).associateBy { it.first }
        assertEquals(listOf("PPTH", "PWV3", "PCOB", "PCOB", "PCO2", "PCO2", "PWV5"), sections(ext).map { it.first })
        assertEquals(Pair(0x18, 0x18 + 1500), e["PWV3"]!!.let { it.second to it.third })
        assertEquals(Pair(0x18, 0x18 + 3000), e["PWV5"]!!.let { it.second to it.third })
        // No analysis: no waveform sections, but the cue lists are still there.
        assertEquals(listOf("PPTH", "PVBR", "PQTZ", "PCOB", "PCOB"), sections(RekordboxAnlzWriter.writeDat("/a.mp3", emptyList())).map { it.first })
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

    @Test
    fun foldersPlaylistsAndTrackFields_roundTrip() {
        val tracks = listOf(
            track(1, "One").copy(comment = "#peak #vocal", rating = 4, color = 3),
            track(2, "Two"),
            track(3, "Three").copy(comment = "#warm", rating = 5, color = 8),
        )
        val lists = RekordboxExport.buildPlaylists(
            listOf(
                "DS / Temple" to listOf(3, 1),
                "DS / Spy" to listOf(1, 2),
                "JG / Darkside" to listOf(2),
            ),
        )
        val pdb = RekordboxPdbWriter.write(tracks, lists)
        val tree = RekordboxPdb.parsePlaylistTree(pdb)
        assertEquals(listOf("DS", "Spy", "Temple", "JG", "Darkside"), tree.map { it.name })
        assertEquals(listOf(true, false, false, true, false), tree.map { it.isFolder })
        assertEquals(listOf(0, 1, 1, 0, 4), tree.map { it.parentId })
        val entries = RekordboxPdb.parsePlaylistEntries(pdb)
        assertEquals(listOf(1, 2), entries[2]!!.sortedBy { it.first }.map { it.second })
        assertEquals(listOf(3, 1), entries[3]!!.sortedBy { it.first }.map { it.second })
        assertEquals(listOf(2), entries[5]!!.map { it.second })

        // Comment (string 16), colour (0x58) and rating (0x59) straight from the rows.
        val lenPage = le4(pdb, 4)
        var firstPage = 0
        var lastPage = 0
        for (i in 0 until le4(pdb, 8)) {
            val p = 0x1c + i * 16
            if (le4(pdb, p) == 0) { firstPage = le4(pdb, p + 8); lastPage = le4(pdb, p + 12) }
        }
        val seen = HashMap<Int, Triple<String, Int, Int>>()
        RekordboxPdb.forEachRow(pdb, lenPage, firstPage, lastPage) { row ->
            val off = le4(pdb, row + 0x5e + 16 * 2) and 0xffff
            seen[le4(pdb, row + 0x48)] = Triple(
                RekordboxPdb.readString(pdb, row + off), pdb[row + 0x58].toInt(), pdb[row + 0x59].toInt(),
            )
        }
        assertEquals(Triple("#peak #vocal", 3, 4), seen[1])
        assertEquals(Triple("", 0, 0), seen[2])
        assertEquals(Triple("#warm", 8, 5), seen[3])
        File("build/rekordbox-writer-test").mkdirs()
        File("build/rekordbox-writer-test/folders.pdb").writeBytes(pdb)
    }

    private fun le4(b: ByteArray, p: Int) =
        (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8) or
            ((b[p + 2].toInt() and 0xff) shl 16) or ((b[p + 3].toInt() and 0xff) shl 24)
}
