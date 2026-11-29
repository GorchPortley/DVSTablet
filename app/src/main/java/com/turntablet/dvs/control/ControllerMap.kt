package com.turntablet.dvs.control

import org.json.JSONObject

/** Names a map may bind to. Anything else in a JSON file is ignored (and flagged by the tests). */
object Act {
    const val PLAY = "play"
    const val CUE = "cue"
    const val HOTCUE = "hotcue"             // arg = pad 0..7: jump, or set when empty
    const val HOTCUE_CLEAR = "hotcue_clear" // arg = pad 0..7
    const val LOOP = "loop"                 // arg = beats
    const val LOOP_EXIT = "loop_exit"
    const val BEATJUMP = "beatjump"         // arg = beats, negative = back
    const val LOAD = "load"
    const val BROWSE = "browse"             // relative encoder
    const val BROWSE_PRESS = "browse_press"
    const val MODE = "mode"                 // arg 0 ABS, 1 REL, 2 INT
    const val PITCH = "pitch"               // absolute fader; arg = range in percent, negative inverts
    const val JOG = "jog"                   // relative encoder
    const val JOG_TOUCH = "jog_touch"

    // Mixer: dispatched to the T-041 mixer when it exists, inert before that.
    const val VOLUME = "vol"
    const val TRIM = "trim"
    const val EQ_HI = "eq_hi"
    const val EQ_MID = "eq_mid"
    const val EQ_LOW = "eq_low"
    const val CHANNEL_CUE = "pfl"
    const val CROSSFADER = "crossfader"
    const val MASTER = "master"

    val MIXER = setOf(VOLUME, TRIM, EQ_HI, EQ_MID, EQ_LOW, CHANNEL_CUE, CROSSFADER, MASTER)

    val ALL = setOf(
        PLAY, CUE, HOTCUE, HOTCUE_CLEAR, LOOP, LOOP_EXIT, BEATJUMP, LOAD, BROWSE,
        BROWSE_PRESS, MODE, PITCH, JOG, JOG_TOUCH,
    ) + MIXER

    /** Actions that take a deck, for the learn picker. Browse, crossfader and master do not. */
    val DECKLESS = setOf(BROWSE, BROWSE_PRESS, CROSSFADER, MASTER)
}

/** How a relative control encodes its direction. */
enum class Enc {
    /** Absolute value. */
    ABS,
    /** Jog wheels: 64 is still, above is clockwise, below is counter-clockwise. */
    CENTER64,
    /** Browse encoders: 1..63 clockwise, 65..127 counter-clockwise (two's complement). */
    TWOS,
}

fun decodeDelta(enc: Enc, value: Int): Int = when (enc) {
    Enc.ABS -> value
    Enc.CENTER64 -> value - 64
    Enc.TWOS -> if (value >= 64) value - 128 else value
}

data class Binding(
    val type: MidiType,
    /** 0..15, or -1 for any channel. */
    val channel: Int,
    val data1: Int,
    val action: String,
    val deck: Int = 0,
    val arg: Double = 0.0,
    val enc: Enc = Enc.ABS,
) {
    /** One line for the settings store; the inverse of [decode]. */
    fun encode(): String = "${type.name}|$channel|$data1|$action|$deck|$arg|${enc.name}"

    companion object {
        fun decode(line: String): Binding? = try {
            val p = line.split('|')
            Binding(
                MidiType.valueOf(p[0]), p[1].toInt(), p[2].toInt(), p[3],
                p[4].toInt(), p[5].toDouble(), Enc.valueOf(p[6]),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** What a JSON "msg" string means: status and data1 in hex, e.g. "97 00", "B0 13", "E0". */
fun parseMsg(msg: String, bits14: Boolean): Triple<MidiType, Int, Int>? {
    val p = msg.trim().split(Regex("\\s+"))
    val status = p.getOrNull(0)?.toIntOrNull(16) ?: return null
    val d1 = if (p.size > 1) p[1].toIntOrNull(16) ?: return null else 0
    val ch = status and 0x0F
    val type = when (status and 0xF0) {
        0x80, 0x90 -> MidiType.NOTE
        0xB0 -> if (bits14) MidiType.CC14 else MidiType.CC
        0xE0 -> MidiType.PITCH_BEND
        else -> return null
    }
    return Triple(type, ch, d1)
}

/**
 * A controller's message-to-action table. Lookup is exact on (type, channel,
 * data1), falling back to a binding with channel -1.
 */
class ControllerMap(
    val name: String,
    /** Where the bindings came from, for the Setup readout. */
    val source: String,
    /** Case-insensitive fragments of the MIDI device name this map is for. */
    val match: List<String>,
    val bindings: List<Binding>,
) {
    private val table: Map<Int, Binding> = HashMap<Int, Binding>().also { m ->
        for (b in bindings) m[key(b.type, b.channel, b.data1)] = b
    }

    fun lookup(e: MidiEvent): Binding? =
        table[key(e.type, e.channel, e.data1)] ?: table[key(e.type, -1, e.data1)]

    fun matches(deviceName: String): Boolean =
        match.any { deviceName.contains(it, ignoreCase = true) }

    /**
     * This map with [extra] layered on top. A learned binding replaces the
     * built-in one on the same message and the built-in one for the same
     * action and deck, so re-binding a button moves it rather than doubling it.
     */
    fun withLearned(extra: List<Binding>): ControllerMap {
        if (extra.isEmpty()) return this
        val kept = bindings.filter { old ->
            extra.none { n ->
                key(n.type, n.channel, n.data1) == key(old.type, old.channel, old.data1) ||
                    (n.action == old.action && n.deck == old.deck && n.arg == old.arg)
            }
        }
        return ControllerMap(name, source, match, kept + extra)
    }

    companion object {
        private fun key(type: MidiType, channel: Int, data1: Int) =
            (type.ordinal shl 16) or ((channel + 1) shl 8) or data1

        /** A map with nothing built in, for a controller we have no file for. */
        fun empty(deviceName: String) = ControllerMap(deviceName, "MIDI learn only", emptyList(), emptyList())

        /**
         * JSON shape: {"name", "source", "match": [..], "bindings": [{"msg": "97 00",
         * "action": "hotcue", "deck": 0, "arg": 0, "bits": 14, "enc": "center64"}]}.
         * Unknown actions and unparseable messages are skipped.
         */
        fun fromJson(text: String): ControllerMap {
            val o = JSONObject(text)
            val match = o.optJSONArray("match")
            val list = ArrayList<Binding>()
            val arr = o.getJSONArray("bindings")
            for (i in 0 until arr.length()) {
                val b = arr.getJSONObject(i)
                val action = b.getString("action")
                if (action !in Act.ALL) continue
                val (type, ch, d1) = parseMsg(b.getString("msg"), b.optInt("bits", 7) == 14) ?: continue
                val enc = when (b.optString("enc", "abs").lowercase()) {
                    "center64" -> Enc.CENTER64
                    "twos" -> Enc.TWOS
                    else -> Enc.ABS
                }
                list += Binding(type, ch, d1, action, b.optInt("deck", 0), b.optDouble("arg", 0.0), enc)
            }
            return ControllerMap(
                o.getString("name"),
                o.optString("source", ""),
                List(match?.length() ?: 0) { match!!.getString(it) },
                list,
            )
        }
    }
}
