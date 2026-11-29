package com.turntablet.dvs.control

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.turntablet.dvs.data.Settings

/** What MIDI learn is waiting to bind. */
data class LearnTarget(val action: String, val deck: Int, val arg: Double)

/**
 * Owns the MIDI input, the active map for the connected controller and MIDI
 * learn. Messages are parsed and looked up on the MIDI thread; only matched
 * actions (and, while Setup is open, the readout) are posted to the main
 * thread. With no device attached none of it runs.
 */
class ControllerHost(
    private val context: Context,
    private val settings: Settings,
    private val controls: DeckControls,
) {
    var devices by mutableStateOf<List<String>>(emptyList())
        private set
    var openDevice by mutableStateOf<String?>(null)
        private set
    var mapName by mutableStateOf("")
        private set
    var mapSource by mutableStateOf("")
        private set
    var learnedCount by mutableStateOf(0)
        private set
    var lastMessage by mutableStateOf("")
        private set
    var learning by mutableStateOf<LearnTarget?>(null)
        private set
    var learnNote by mutableStateOf("")
        private set

    /** True while the Setup readout is on screen; off, no readout traffic is posted. */
    @Volatile
    var monitor = false

    @Volatile
    private var map: ControllerMap = ControllerMap.empty("")

    @Volatile
    private var learnTarget: LearnTarget? = null

    private var baseMap: ControllerMap = map
    private var learned = mutableListOf<Binding>()
    private var mapFor: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val builtIn: List<ControllerMap> by lazy { loadBuiltIn() }
    private val midi = MidiInput(context, ::onEvent, ::onChanged)

    fun start() {
        if (!midi.available) return
        midi.start()
        settings.getString(DEVICE_KEY, "").takeIf { it.isNotEmpty() }?.let { midi.select(it) }
    }

    fun stop() = midi.stop()

    fun selectDevice(name: String) {
        settings.putString(DEVICE_KEY, name)
        midi.select(name)
    }

    fun startLearn(action: String, deck: Int, arg: Double) {
        val t = LearnTarget(action, deck, arg)
        learnTarget = t
        learning = t
        learnNote = "Move or press the control now"
    }

    fun cancelLearn() {
        learnTarget = null
        learning = null
        learnNote = ""
    }

    fun forgetLearned() {
        val dev = openDevice ?: return
        learned.clear()
        settings.putString(LEARNED_KEY + dev, "")
        applyMap()
    }

    // ---- MIDI thread ------------------------------------------------------

    private fun onEvent(e: MidiEvent) {
        if (learnTarget != null) {
            main.post { learn(e) }
            return
        }
        val b = map.lookup(e)
        if (monitor) {
            val line = if (b == null) "$e  (unmapped)" else "$e  ->  ${b.action} deck ${b.deck + 1}"
            main.post { lastMessage = line }
        }
        if (b != null) main.post { Dispatch.run(b, e, controls) }
    }

    private fun onChanged(names: List<String>, open: String?) {
        main.post {
            devices = names
            openDevice = open
            if (open != mapFor) {
                mapFor = open
                if (open == null) {
                    baseMap = ControllerMap.empty("")
                    learned = mutableListOf()
                } else {
                    baseMap = builtIn.firstOrNull { it.matches(open) } ?: ControllerMap.empty(open)
                    learned = settings.getString(LEARNED_KEY + open, "")
                        .lines().mapNotNullTo(mutableListOf()) { Binding.decode(it) }
                }
                applyMap()
            }
        }
    }

    // ---- main thread ------------------------------------------------------

    private fun applyMap() {
        map = baseMap.withLearned(learned)
        mapName = if (openDevice == null) "" else baseMap.name
        mapSource = baseMap.source
        learnedCount = learned.size
    }

    private fun learn(e: MidiEvent) {
        val t = learnTarget ?: return
        lastMessage = e.toString()
        val relative = t.action == Act.JOG || t.action == Act.BROWSE
        val analog = relative || t.action == Act.PITCH || t.action in Act.MIXER && t.action != Act.CHANNEL_CUE
        val accept = when {
            // A 14-bit control reports its 7-bit MSB first; wait for the full value.
            t.action == Act.PITCH -> e.type == MidiType.CC14 || e.type == MidiType.PITCH_BEND
            relative -> e.type == MidiType.CC
            analog -> e.type != MidiType.NOTE
            else -> e.value > 0 && (e.type == MidiType.NOTE || e.type == MidiType.CC)
        }
        if (!accept) return
        val enc = when (t.action) {
            Act.JOG -> Enc.CENTER64
            Act.BROWSE -> Enc.TWOS
            else -> Enc.ABS
        }
        val b = Binding(e.type, e.channel, e.data1, t.action, t.deck, t.arg, enc)
        learned.removeAll {
            (it.action == b.action && it.deck == b.deck && it.arg == b.arg) ||
                (it.type == b.type && it.channel == b.channel && it.data1 == b.data1)
        }
        learned.add(b)
        openDevice?.let { settings.putString(LEARNED_KEY + it, learned.joinToString("\n") { l -> l.encode() }) }
        learnTarget = null
        learning = null
        learnNote = "Bound $e to ${b.action}"
        applyMap()
    }

    private fun loadBuiltIn(): List<ControllerMap> {
        val am = context.assets
        return (am.list("controllers") ?: emptyArray()).filter { it.endsWith(".json") }.mapNotNull {
            try {
                ControllerMap.fromJson(am.open("controllers/$it").bufferedReader().use { r -> r.readText() })
            } catch (_: Exception) {
                null
            }
        }
    }

    private companion object {
        const val DEVICE_KEY = "controller_device"
        const val LEARNED_KEY = "controller_learned_"
    }
}
