package com.turntablet.dvs.control

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.HandlerThread

enum class MidiType { NOTE, CC, CC14, PITCH_BEND }

/**
 * One decoded message. [value] is the velocity / controller value (0..127),
 * or 0..16383 for [MidiType.CC14] and [MidiType.PITCH_BEND]. A note-off is a
 * [MidiType.NOTE] with value 0, as is a note-on with velocity 0.
 */
data class MidiEvent(val type: MidiType, val channel: Int, val data1: Int, val value: Int) {
    override fun toString(): String = when (type) {
        MidiType.NOTE -> "NOTE ch${channel + 1} #%02X v=%d".format(data1, value)
        MidiType.CC -> "CC ch${channel + 1} #%02X v=%d".format(data1, value)
        MidiType.CC14 -> "CC14 ch${channel + 1} #%02X v=%d".format(data1, value)
        MidiType.PITCH_BEND -> "BEND ch${channel + 1} v=%d".format(value)
    }
}

/**
 * Byte-stream parser: running status, realtime bytes interleaved with data,
 * system exclusive skipped. CC 0..31 are also paired with CC 32..63 as the
 * MSB/LSB halves of a 14-bit value: the MSB is reported as a normal 7-bit
 * [MidiType.CC], and when its LSB arrives a [MidiType.CC14] with the combined
 * value is reported under the MSB's controller number.
 *
 * Not thread-safe; one parser per port.
 */
class MidiParser(private val sink: (MidiEvent) -> Unit) {
    private var status = 0
    private var have = 0
    private var d1 = 0
    private var inSysex = false
    private val msb = Array(16) { IntArray(32) { -1 } }

    fun feed(buf: ByteArray, offset: Int, count: Int) {
        for (i in offset until offset + count) byte(buf[i].toInt() and 0xFF)
    }

    private fun byte(b: Int) {
        if (b >= 0xF8) return // realtime: may sit anywhere, changes nothing
        if (b >= 0x80) {
            if (b == 0xF0) { inSysex = true; status = 0; have = 0; return }
            if (b == 0xF7) { inSysex = false; status = 0; have = 0; return }
            inSysex = false
            have = 0
            // System common messages cancel running status and are ignored.
            status = if (b >= 0xF0) 0 else b
            return
        }
        if (inSysex || status == 0) return
        val needed = if ((status and 0xF0) == 0xC0 || (status and 0xF0) == 0xD0) 1 else 2
        if (needed == 1) {
            return // program change / channel pressure: not used
        }
        if (have == 0) {
            d1 = b
            have = 1
            return
        }
        have = 0
        message(status, d1, b)
    }

    private fun message(st: Int, a: Int, b: Int) {
        val ch = st and 0x0F
        when (st and 0xF0) {
            0x90 -> sink(MidiEvent(MidiType.NOTE, ch, a, b))
            0x80 -> sink(MidiEvent(MidiType.NOTE, ch, a, 0))
            0xB0 -> {
                if (a < 32) msb[ch][a] = b
                else if (a < 64 && msb[ch][a - 32] >= 0) {
                    sink(MidiEvent(MidiType.CC14, ch, a - 32, (msb[ch][a - 32] shl 7) or b))
                    return
                }
                sink(MidiEvent(MidiType.CC, ch, a, b))
            }
            0xE0 -> sink(MidiEvent(MidiType.PITCH_BEND, ch, 0, (b shl 7) or a))
        }
    }
}

/**
 * USB MIDI input through [MidiManager]: lists devices that send MIDI, opens
 * one, and re-opens on attach. Messages are parsed on a private thread and
 * handed to [onEvent] from there; the caller must hop to the main thread
 * itself. Nothing here logs or allocates per message beyond the event object.
 */
class MidiInput(
    context: Context,
    private val onEvent: (MidiEvent) -> Unit,
    /** Called (on the MIDI thread) whenever the device list or open device changes. */
    private val onChanged: (devices: List<String>, open: String?) -> Unit,
) {
    private val manager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private val thread = HandlerThread("TurnTabletMidi")
    private lateinit var handler: Handler

    private var infos: List<MidiDeviceInfo> = emptyList()
    private var wanted: String? = null
    private var opening: String? = null
    private var openName: String? = null
    private var device: MidiDevice? = null
    private var port: MidiOutputPort? = null

    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) = refresh()
        override fun onDeviceRemoved(info: MidiDeviceInfo) = refresh()
    }

    val available: Boolean get() = manager != null

    fun start() {
        val m = manager ?: return
        thread.start()
        handler = Handler(thread.looper)
        handler.post {
            m.registerDeviceCallback(callback, handler)
            refresh()
        }
    }

    fun stop() {
        val m = manager ?: return
        handler.post {
            m.unregisterDeviceCallback(callback)
            closeCurrent()
            thread.quitSafely()
        }
    }

    /** Opens the named device, or the first one present when [name] is null. */
    fun select(name: String?) {
        if (manager == null) return
        handler.post { wanted = name; refresh() }
    }

    private fun nameOf(info: MidiDeviceInfo): String {
        val p = info.properties
        return p.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: p.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "MIDI device ${info.id}"
    }

    // Always runs on the MIDI thread.
    private fun refresh() {
        val m = manager ?: return
        infos = m.devices.filter { it.outputPortCount > 0 && it.type == MidiDeviceInfo.TYPE_USB }
        val names = infos.map { nameOf(it) }
        val target = wanted?.takeIf { it in names } ?: names.firstOrNull()
        if (target != openName && target != opening) {
            closeCurrent()
            if (target != null) open(m, infos[names.indexOf(target)], target)
        }
        onChanged(names, openName)
    }

    private fun open(m: MidiManager, info: MidiDeviceInfo, name: String) {
        opening = name
        m.openDevice(info, { dev ->
            opening = null
            if (dev == null) { onChanged(infos.map { nameOf(it) }, null); return@openDevice }
            val p = dev.openOutputPort(0)
            if (p == null) {
                dev.close()
                onChanged(infos.map { nameOf(it) }, null)
                return@openDevice
            }
            val parser = MidiParser(onEvent)
            p.connect(object : MidiReceiver() {
                override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                    parser.feed(msg, offset, count)
                }
            })
            device = dev
            port = p
            openName = name
            onChanged(infos.map { nameOf(it) }, name)
        }, handler)
    }

    private fun closeCurrent() {
        try { port?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        port = null
        device = null
        openName = null
        opening = null
    }
}
