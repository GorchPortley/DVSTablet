package com.turntablet.dvs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug-build-only adb command channel (W-07). It lives in src/debug, so this
 * class and its manifest entry do not exist in a release APK.
 *
 *   adb shell am broadcast -p com.turntablet.dvs -a com.turntablet.dvs.DEBUG \
 *       --es cmd state|set|capture|tone [--es key K --es value V] [--es id X]
 *
 * Each command answers with exactly one logcat line on tag TurnTablet:
 * `STATE {json}` for `state`, `ACK {json}` for the others. Both echo the
 * optional `id` extra so `tools/tt.py cmd` can pick out its own reply. Only
 * existing ViewModel functions are called; nothing here adds app behaviour.
 * onReceive runs on the main thread, like the UI that normally calls them.
 */
class DebugCommands : BroadcastReceiver() {

    companion object {
        private const val TAG = "TurnTablet"
        private const val ACTION = "com.turntablet.dvs.DEBUG"
        private const val KEYS = "rate buffer block queue alignment outoffset format phono ramp " +
            "gain.N inpair.N outpair.N swap.N"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val args = HashMap<String, String>()
        intent.extras?.let { b -> for (k in b.keySet()) b.get(k)?.let { args[k] = it.toString() } }
        val id = args["id"]
        val cmd = args["cmd"] ?: ""
        val vm = DjViewModel.debugHost
        val reply = when {
            vm == null -> ack(id, cmd, false, "no ViewModel: launch the app first")
            else -> try {
                // Application context: the receiver's own context may not
                // register receivers, which the USB re-open path does.
                run(vm, context.applicationContext, cmd, args, id)
            } catch (e: Exception) {
                ack(id, cmd, false, e.message ?: e.javaClass.simpleName)
            }
        }
        Log.i(TAG, reply)
    }

    private fun run(vm: DjViewModel, ctx: Context, cmd: String, args: Map<String, String>, id: String?): String =
        when (cmd) {
            "state" -> state(vm, id)
            "set" -> {
                val key = args["key"] ?: throw IllegalArgumentException("set needs key")
                val value = args["value"] ?: throw IllegalArgumentException("set needs value")
                ack(id, cmd, true, set(vm, ctx, key.lowercase(), value))
            }
            "capture" -> {
                val pair = args["pair"]?.toInt() ?: 2 // 2 = inputs 5/6, the Setup chip tt.py uses
                val seconds = args["seconds"]?.toDouble()
                if (seconds != null) vm.captureLoopback(pair, seconds) else vm.captureLoopback(pair)
                ack(id, cmd, true, "capture started on pair $pair; wait for 'capture: wrote' in the log")
            }
            "tone" -> {
                val on = flag(args["on"] ?: throw IllegalArgumentException("tone needs on"))
                vm.enableTestTone(on)
                ack(id, cmd, true, "test tone ${if (on) "on" else "off"}")
            }
            else -> throw IllegalArgumentException("unknown cmd '$cmd' (state, set, capture, tone)")
        }

    private fun state(vm: DjViewModel, id: String?): String {
        val decks = JSONArray()
        for (d in vm.decks) {
            decks.put(
                JSONObject()
                    .put("deck", d.index)
                    .put("mode", modeName(d.mode))
                    .put("loaded", d.loaded)
                    .put("playing", d.playing)
                    .put("locked", d.locked)
                    .put("position", num(d.position))
                    .put("bpm", num(d.bpm))
                    .put("track", d.track?.title ?: JSONObject.NULL)
            )
        }
        val root = JSONObject()
        if (id != null) root.put("id", id)
        root.put("device", vm.audio.name)
            .put("connected", vm.audio.connected)
            .put("rate", vm.audio.sampleRate)
            .put("rateSetting", vm.sampleRate)
            .put("error", vm.audio.error)
            .put("testTone", vm.testTone)
            .put("decks", decks)
        return "STATE $root"
    }

    /** Applies one Setup-sheet setting through its ViewModel function; returns a note. */
    private fun set(vm: DjViewModel, ctx: Context, key: String, value: String): String {
        val base = key.substringBefore('.')
        val deck = key.substringAfter('.', "").toIntOrNull()
        fun deckIndex(): Int {
            if (deck == null || deck !in 0 until DjViewModel.NUM_DECKS)
                throw IllegalArgumentException("$base needs a deck: $base.0 .. $base.${DjViewModel.NUM_DECKS - 1}")
            return deck
        }
        when (base) {
            "rate" -> vm.applySampleRate(ctx, value.toInt())
            "buffer" -> vm.applyBufferFrames(ctx, value.toInt())
            "block" -> vm.applyBlockFrames(ctx, value.toInt())
            "queue" -> vm.applyOutQueueDepth(ctx, value.toInt())
            "alignment" -> vm.applyAlignmentOverride(ctx, value.toInt())
            "outoffset" -> vm.applyOutOffsetOverride(ctx, value.toInt())
            "format" -> vm.setTimecode(value, vm.phono)
            "phono" -> vm.setTimecode(vm.timecodeFormat, flag(value))
            "ramp" -> vm.enableRampTest(flag(value))
            "gain" -> vm.setInputGainDb(deckIndex(), value.toInt())
            "inpair" -> vm.setInputPair(deckIndex(), value.toInt())
            "outpair" -> vm.setOutputPair(deckIndex(), value.toInt())
            "swap" -> vm.setInputSwap(deckIndex(), flag(value))
            else -> throw IllegalArgumentException("unknown key '$key' (known: $KEYS)")
        }
        return "$key=$value requested (device re-opens and setTimecode run asynchronously: re-run state)"
    }

    private fun flag(s: String): Boolean = when (s.lowercase()) {
        "on", "true", "1", "yes" -> true
        "off", "false", "0", "no" -> false
        else -> throw IllegalArgumentException("'$s' is not on/off")
    }

    private fun modeName(mode: Int) = when (mode) {
        NativeEngine.MODE_ABSOLUTE -> "absolute"
        NativeEngine.MODE_RELATIVE -> "relative"
        NativeEngine.MODE_INTERNAL -> "internal"
        else -> "mode$mode"
    }

    /** JSON cannot carry NaN/Infinity; round to a readable precision. */
    private fun num(x: Double) = if (x.isFinite()) Math.round(x * 1000) / 1000.0 else 0.0

    private fun ack(id: String?, cmd: String, ok: Boolean, msg: String): String {
        val o = JSONObject()
        if (id != null) o.put("id", id)
        o.put("cmd", cmd).put("ok", ok).put("msg", msg)
        return "ACK $o"
    }
}
