package com.turntablet.dvs.control

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerTest {
    private fun parse(vararg bytes: Int): List<MidiEvent> {
        val out = ArrayList<MidiEvent>()
        val p = MidiParser { out += it }
        val b = ByteArray(bytes.size) { bytes[it].toByte() }
        p.feed(b, 0, b.size)
        return out
    }

    @Test fun noteOnAndOff() {
        val e = parse(0x91, 0x0B, 0x7F, 0x81, 0x0B, 0x40, 0x91, 0x0B, 0x00)
        assertEquals(
            listOf(
                MidiEvent(MidiType.NOTE, 1, 0x0B, 0x7F),
                MidiEvent(MidiType.NOTE, 1, 0x0B, 0),
                MidiEvent(MidiType.NOTE, 1, 0x0B, 0),
            ),
            e,
        )
    }

    @Test fun runningStatus() {
        val e = parse(0x97, 0x00, 0x7F, 0x01, 0x7F, 0x02, 0x00)
        assertEquals(listOf(0 to 0x7F, 1 to 0x7F, 2 to 0), e.map { it.data1 to it.value })
        assertTrue(e.all { it.type == MidiType.NOTE && it.channel == 7 })
    }

    @Test fun realtimeAndSysexAreSkipped() {
        val e = parse(0x90, 0x0B, 0xF8, 0x7F, 0xF0, 0x00, 0x40, 0x05, 0xF7, 0x90, 0x0C, 0x7F)
        assertEquals(listOf(0x0B, 0x0C), e.map { it.data1 })
    }

    @Test fun dataBeforeAnyStatusIsDropped() {
        assertTrue(parse(0x10, 0x20, 0x30).isEmpty())
    }

    @Test fun cc14PairsMsbAndLsb() {
        val e = parse(0xB0, 0x00, 0x40, 0xB0, 0x20, 0x01)
        assertEquals(MidiEvent(MidiType.CC, 0, 0, 0x40), e[0])
        assertEquals(MidiEvent(MidiType.CC14, 0, 0, (0x40 shl 7) or 1), e[1])
        assertEquals(2, e.size)
    }

    @Test fun cc14PerChannelAndRunningStatus() {
        val e = parse(0xB0, 0x13, 0x10, 0xB1, 0x13, 0x20, 0xB1, 0x33, 0x05, 0xB0, 0x33, 0x06)
        val wide = e.filter { it.type == MidiType.CC14 }
        assertEquals(listOf(1 to ((0x20 shl 7) or 5), 0 to ((0x10 shl 7) or 6)), wide.map { it.channel to it.value })
    }

    @Test fun lsbWithoutMsbIsPlainCc() {
        val e = parse(0xB0, 0x22, 0x41)
        assertEquals(listOf(MidiEvent(MidiType.CC, 0, 0x22, 0x41)), e)
    }

    @Test fun pitchBend() {
        val e = parse(0xE2, 0x01, 0x40)
        assertEquals(MidiEvent(MidiType.PITCH_BEND, 2, 0, (0x40 shl 7) or 1), e[0])
    }

    @Test fun messageSplitAcrossFeeds() {
        val out = ArrayList<MidiEvent>()
        val p = MidiParser { out += it }
        p.feed(byteArrayOf(0x90.toByte(), 0x0B), 0, 2)
        p.feed(byteArrayOf(0x7F), 0, 1)
        assertEquals(1, out.size)
    }

    private val map = ControllerMap(
        "t", "", listOf("DDJ-X"),
        listOf(
            Binding(MidiType.NOTE, 0, 0x0B, Act.PLAY, 0),
            Binding(MidiType.NOTE, 1, 0x0B, Act.PLAY, 1),
            Binding(MidiType.NOTE, -1, 0x30, Act.LOAD, 0),
            Binding(MidiType.CC14, 0, 0, Act.PITCH, 0, -8.0),
        ),
    )

    @Test fun lookupByChannel() {
        assertEquals(0, map.lookup(MidiEvent(MidiType.NOTE, 0, 0x0B, 127))!!.deck)
        assertEquals(1, map.lookup(MidiEvent(MidiType.NOTE, 1, 0x0B, 127))!!.deck)
        assertNull(map.lookup(MidiEvent(MidiType.NOTE, 2, 0x0B, 127)))
    }

    @Test fun anyChannelFallback() {
        assertNotNull(map.lookup(MidiEvent(MidiType.NOTE, 9, 0x30, 127)))
    }

    @Test fun typesAreDistinct() {
        assertNull(map.lookup(MidiEvent(MidiType.CC, 0, 0, 5)))
        assertNotNull(map.lookup(MidiEvent(MidiType.CC14, 0, 0, 5)))
    }

    @Test fun matchesDeviceName() {
        assertTrue(map.matches("Pioneer DDJ-X MIDI 1"))
        assertTrue(map.matches("pioneer ddj-x"))
        assertTrue(!map.matches("Launchpad"))
    }

    @Test fun learnedReplacesByMessageAndByAction() {
        val moved = Binding(MidiType.NOTE, 0, 0x55, Act.PLAY, 0)
        val m = map.withLearned(listOf(moved))
        assertNull(m.lookup(MidiEvent(MidiType.NOTE, 0, 0x0B, 1)))
        assertEquals(Act.PLAY, m.lookup(MidiEvent(MidiType.NOTE, 0, 0x55, 1))!!.action)
        // The other deck's play is untouched.
        assertNotNull(m.lookup(MidiEvent(MidiType.NOTE, 1, 0x0B, 1)))

        val taken = Binding(MidiType.NOTE, 1, 0x0B, Act.LOAD, 1)
        val m2 = map.withLearned(listOf(taken))
        assertEquals(Act.LOAD, m2.lookup(MidiEvent(MidiType.NOTE, 1, 0x0B, 1))!!.action)
    }

    @Test fun bindingRoundTrip() {
        val b = Binding(MidiType.CC, 3, 0x22, Act.JOG, 1, 0.5, Enc.CENTER64)
        assertEquals(b, Binding.decode(b.encode()))
        assertNull(Binding.decode("garbage"))
    }

    @Test fun deltas() {
        assertEquals(3, decodeDelta(Enc.CENTER64, 67))
        assertEquals(-2, decodeDelta(Enc.CENTER64, 62))
        assertEquals(1, decodeDelta(Enc.TWOS, 1))
        assertEquals(-1, decodeDelta(Enc.TWOS, 127))
    }

    @Test fun pitchRange() {
        assertEquals(1.0, Dispatch.pitchFor(0.5, 8.0), 1e-9)
        assertEquals(1.08, Dispatch.pitchFor(1.0, 8.0), 1e-9)
        assertEquals(1.08, Dispatch.pitchFor(0.0, -8.0), 1e-9)
    }

    @Test fun msgParsing() {
        assertEquals(Triple(MidiType.NOTE, 7, 0), parseMsg("97 00", false))
        assertEquals(Triple(MidiType.CC14, 1, 0x13), parseMsg("B1 13", true))
        assertEquals(Triple(MidiType.PITCH_BEND, 0, 0), parseMsg("E0", false))
        assertNull(parseMsg("F0 01", false))
    }

    // The shipped maps: every action is a known one, every message parses, no message is bound twice.
    @Test fun shippedMapsAreSound() {
        val dir = File("src/main/assets/controllers")
        val files = dir.listFiles { f -> f.name.endsWith(".json") }!!
        assertTrue(files.size >= 2)
        val entry = Regex("""\{"msg": "([^"]+)", "action": "([^"]+)", "deck": (\d+)(.*)\}""")
        for (f in files) {
            val text = f.readText()
            assertTrue(f.name, text.contains("\"source\": \"") && text.contains("pioneerdj.com"))
            val seen = HashSet<String>()
            var count = 0
            for (m in entry.findAll(text)) {
                count++
                val (msg, action, _, rest) = m.destructured
                assertTrue("${f.name}: unknown action $action", action in Act.ALL)
                val bits14 = rest.contains("\"bits\": 14")
                val parsed = parseMsg(msg, bits14)
                assertNotNull("${f.name}: bad msg $msg", parsed)
                assertTrue("${f.name}: $msg bound twice", seen.add("$msg/$bits14"))
            }
            assertTrue("${f.name}: too few bindings", count > 60)
        }
    }
}
