package com.turntablet.dvs.data

import kotlin.math.ln

/** A key on the Camelot wheel: [number] 1-12, [minor] is the A ring, major the B ring. */
data class CamelotKey(val number: Int, val minor: Boolean) {
    override fun toString() = "$number${if (minor) "A" else "B"}"
}

enum class KeyMatch { NONE, WEAK, FULL }

/**
 * Harmonic mixing helpers (T-071). The library holds whatever spelling the
 * importer or tag gave it (rekordbox `Am`, Mixed In Key `08A`, Open Key `1m`...);
 * [parse] folds them all onto the Camelot wheel.
 */
object Keys {
    private val camelot = Regex("(\\d{1,2})\\s*([ab])")
    private val openKey = Regex("(\\d{1,2})\\s*([md])")
    private val musical = Regex("([a-g])\\s*([#♯]|b|♭)?\\s*(m|min|minor|moll|maj|major|dur)?")

    /** Pitch class (C = 0) of each natural note. */
    private val natural = mapOf('c' to 0, 'd' to 2, 'e' to 4, 'f' to 5, 'g' to 7, 'a' to 9, 'b' to 11)

    private val flatNames = arrayOf("C", "Db", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private val minorNames = arrayOf("Cm", "C#m", "Dm", "Ebm", "Em", "Fm", "F#m", "Gm", "G#m", "Am", "Bbm", "Bm")

    /** Camelot number of the major key on pitch class [pc]: C = 8B, G = 9B... */
    private fun majorNumber(pc: Int): Int = (8 + 7 * pc).mod(12).let { if (it == 0) 12 else it }

    fun parse(raw: String): CamelotKey? {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return null
        camelot.matchEntire(s)?.let {
            val n = it.groupValues[1].toInt()
            return if (n in 1..12) CamelotKey(n, it.groupValues[2] == "a") else null
        }
        openKey.matchEntire(s)?.let {
            val n = it.groupValues[1].toInt()
            if (n !in 1..12) return null
            // Open Key 1d is C major (8B), 1m is A minor (8A): shifted by 7.
            return CamelotKey((n + 6) % 12 + 1, it.groupValues[2] == "m")
        }
        // A bare single `m` / `M` means minor / major, which lowercasing lost.
        val rawNote = raw.trim()
        val m = musical.matchEntire(s) ?: return null
        var pc = natural.getValue(m.groupValues[1][0])
        when (m.groupValues[2]) {
            "#", "♯" -> pc += 1
            "b", "♭" -> pc -= 1
        }
        pc = pc.mod(12)
        val q = m.groupValues[3]
        val minor = when (q) {
            "m", "min", "minor", "moll" -> !(q == "m" && rawNote.endsWith("M"))
            else -> false
        }
        return if (minor) CamelotKey(majorNumber(pc + 3), true) else CamelotKey(majorNumber(pc), false)
    }

    /** Same key, one step around the wheel, or the relative major/minor. */
    fun match(a: CamelotKey, b: CamelotKey): KeyMatch {
        if (a.minor == b.minor) {
            val d = (a.number - b.number).mod(12)
            if (d == 0 || d == 1 || d == 11) return KeyMatch.FULL
            if (d == 2 || d == 10) return KeyMatch.WEAK // energy boost / drop
        } else if (a.number == b.number) {
            return KeyMatch.FULL
        }
        return KeyMatch.NONE
    }

    fun compatible(a: CamelotKey, b: CamelotKey) = match(a, b) == KeyMatch.FULL

    /** [key] after playing it [semitones] faster (negative: slower); 7 wheel steps per semitone. */
    fun shift(key: CamelotKey, semitones: Int): CamelotKey =
        CamelotKey((key.number - 1 + 7 * semitones).mod(12) + 1, key.minor)

    /**
     * Whole semitones a playback [ratio] (1.0 = nominal) moves the key; 0 below
     * about 6% so ordinary pitch riding does not change the match.
     */
    fun semitones(ratio: Double): Int =
        if (ratio <= 0.0) 0 else (12.0 * ln(ratio) / ln(2.0)).toInt()

    fun musicalName(key: CamelotKey): String {
        val majorPc = (7 * (key.number - 8)).mod(12)
        return if (key.minor) minorNames[(majorPc - 3).mod(12)] else flatNames[majorPc]
    }

    /** What the KEY column shows: the library's own text when it cannot be parsed. */
    fun display(raw: String, asCamelot: Boolean): String {
        val k = parse(raw) ?: return raw
        return if (asCamelot) k.toString() else musicalName(k)
    }

    /**
     * Applies the `key:` words of a search [term] to [tracks]. `key:match` keeps tracks
     * compatible with [reference] (none when no deck is playing); `key:8A` keeps tracks
     * in exactly that key. Other words were already handled by the SQL query.
     */
    fun filterByTerm(term: String, reference: CamelotKey?, tracks: List<TrackEntry>): List<TrackEntry> {
        var out = tracks
        for (word in term.trim().split(Regex("\\s+"))) {
            if (!word.startsWith("key:", ignoreCase = true)) continue
            val arg = word.substring(4)
            out = if (arg.equals("match", ignoreCase = true)) {
                if (reference == null) emptyList()
                else out.filter { t -> parse(t.musicalKey)?.let { compatible(reference, it) } == true }
            } else {
                val want = parse(arg)
                out.filter { t -> want != null && parse(t.musicalKey) == want }
            }
        }
        return out
    }
}
