package com.turntablet.dvs.data

import android.content.Context

/**
 * Persisted audio and routing settings: a thin typed wrapper over the
 * "settings" SharedPreferences file. Transient state (deck positions, loaded
 * tracks, test tone, capture) is deliberately not kept here.
 */
class Settings(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    companion object {
        const val TIMECODE_FORMAT = "timecode_format"
        const val PHONO = "phono"
        const val ALIGNMENT_OVERRIDE = "alignment_override"
        const val OUT_OFFSET_OVERRIDE = "out_offset_override"
        const val OUT_QUEUE_DEPTH = "out_queue_depth"
        const val SAMPLE_RATE = "sample_rate"
        const val BUFFER_FRAMES = "buffer_frames"
        const val BLOCK_FRAMES = "block_frames"
        const val PREVIEW_PAIR = "preview_pair"
        const val LAST_NI_PRODUCT_ID = "last_ni_product_id"
        /** (vendorId shl 16) or productId of the last Pioneer DJM connected, else -1. */
        const val LAST_PIONEER_ID = "last_pioneer_id"
        const val LAST_AAUDIO_OUT = "last_aaudio_out"
        const val LAST_AAUDIO_IN = "last_aaudio_in"
        const val LIBRARY_FACET = "library_facet"
        const val LIBRARY_DRILL = "library_drill"
        const val LIBRARY_SOURCE_ID = "library_source_id"
        const val LIBRARY_CRATE_ID = "library_crate_id"
        const val LIBRARY_UNSORTED = "library_unsorted"
        const val LIBRARY_SORT = "library_sort"
        const val LIBRARY_CRATE_FOLDER = "library_crate_folder"
        const val LIBRARY_ON_TABLET = "library_on_tablet"
        const val LIBRARY_SCROLL = "library_scroll"
        const val LIBRARY_VIEW = "library_view"
        /** T-083: open control tab of each deck in the stacked mix layout; append the deck index. */
        const val DECK_TAB = "deck_tab_"
        /** T-077: comma-separated ids of the visible track-list columns. */
        const val LIBRARY_COLUMNS = "library_columns"
        /** T-077: left navigation column shown. */
        const val LIBRARY_NAV_OPEN = "library_nav_open"
        /** T-077: highlighted-track strip expanded to the full editor. */
        const val LIBRARY_DETAILS_OPEN = "library_details_open"
        const val SORT_AUTO_NEXT = "sort_auto_next"
        const val SORT_START_PCT = "sort_start_pct"
        const val ZOOM_SECONDS = "zoom_seconds"
        const val OUTPUT_INTERNAL_MIXER = "output_internal_mixer"
        const val CUE_ZONES = "cue_zones"
        const val QUANTIZE = "quantize"
        /** T-075 set recorder: persisted SAF tree URI of the recordings folder. */
        const val REC_FOLDER = "rec_folder"
        /** T-075: input pair recorded in DVS mode; -1 = first pair no deck uses. */
        const val REC_PAIR = "rec_pair"
        /** T-074 MT quality: true = Light (WSOLA), false = High (Signalsmith, default). */
        const val KEY_LOCK_LIGHT = "key_lock_light"
        /** T-076 Appearance: 0 = warm dark (default), 1 = light, 2 = follow system. */
        const val APPEARANCE = "appearance"

        fun inputPair(deck: Int) = "input_pair_$deck"
        fun outputPair(deck: Int) = "output_pair_$deck"
        fun inputSwap(deck: Int) = "input_swap_$deck"
        fun inputGainDb(deck: Int) = "input_gain_db_$deck"
        fun keyLock(deck: Int) = "key_lock_$deck"
    }

    fun getInt(key: String, default: Int): Int = sp.getInt(key, default)
    fun putInt(key: String, value: Int) = sp.edit().putInt(key, value).apply()

    fun getLong(key: String, default: Long): Long = sp.getLong(key, default)
    fun putLong(key: String, value: Long) = sp.edit().putLong(key, value).apply()

    fun getBool(key: String, default: Boolean): Boolean = sp.getBoolean(key, default)
    fun putBool(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    fun getString(key: String, default: String): String = sp.getString(key, default) ?: default
    fun putString(key: String, value: String) = sp.edit().putString(key, value).apply()
}
