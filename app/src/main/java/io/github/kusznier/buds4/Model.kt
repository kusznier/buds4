package io.github.kusznier.buds4

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * Noise-control modes. [setBit]: bit n of the SET mask (payload 01 01 <LE 1 shl n>), also used by the
 * touch-and-hold cycle mask. [reports]: raw values the buds report back for the mode.
 */
enum class NoiseMode(
    val setBit: Int,
    val reports: Set<Int>,
    @StringRes val titleRes: Int,
    @StringRes val shortRes: Int,
    @DrawableRes val iconRes: Int,
) {
    ANC(1, setOf(2, 16, 32, 64, 128), R.string.mode_anc, R.string.mode_anc_short, R.drawable.ic_noise_cancel),
    ADAPTIVE(11, setOf(2048), R.string.mode_adaptive, R.string.mode_adaptive, R.drawable.ic_adaptive),
    TRANSPARENCY(2, setOf(256, 512), R.string.mode_transparency, R.string.mode_transparency, R.drawable.ic_transparency),
    OFF(0, setOf(8), R.string.mode_off, R.string.mode_off_short, R.drawable.ic_noise_off);

    fun setPayload(): ByteArray =
        byteArrayOf(Protocol.STATE_NOISE.toByte(), 1) + Protocol.minimalLe(1 shl setBit)

    companion object {
        fun fromReport(raw: Int): NoiseMode? = entries.firstOrNull { raw in it.reports }

        /** Default tile cycle when the buds have not reported their hold cycle. */
        val DEFAULT_CYCLE = listOf(ANC, TRANSPARENCY, OFF)

        fun cycleMask(modes: Collection<NoiseMode>): Int = modes.fold(0) { mask, m -> mask or (1 shl m.setBit) }

        fun fromCycleMask(mask: Int): List<NoiseMode> = entries.filter { mask and (1 shl it.setBit) != 0 }
    }
}

/** ANC strength: written as its own SET bit, reported as a distinct raw value while ANC is on. */
enum class AncLevel(val setBit: Int, val report: Int, @StringRes val titleRes: Int) {
    SMART(7, 128, R.string.anc_smart),
    DEEP(4, 16, R.string.anc_deep),
    MEDIUM(5, 32, R.string.anc_medium),
    LIGHT(6, 64, R.string.anc_light);

    fun setPayload(): ByteArray =
        byteArrayOf(Protocol.STATE_NOISE.toByte(), 1) + Protocol.minimalLe(1 shl setBit)

    companion object {
        fun fromReport(raw: Int): AncLevel? = entries.firstOrNull { it.report == raw }
    }
}

data class Level(val percent: Int, val charging: Boolean)

data class Battery(val left: Level? = null, val right: Level? = null, val case: Level? = null) {
    fun merge(other: Battery) = Battery(other.left ?: left, other.right ?: right, other.case ?: case)
}

/** Raw wear byte: bit 0 clear = in the case, bit 1 = in an ear, bit 2 = case lid open. */
data class Wear(val raw: Int) {
    val inCase: Boolean get() = raw and 1 == 0
    val inEar: Boolean get() = raw and 2 != 0
    val lidOpen: Boolean get() = raw and 4 != 0
}

data class Wearing(val left: Wear? = null, val right: Wear? = null, val case: Wear? = null) {
    fun merge(other: Wearing) = Wearing(other.left ?: left, other.right ?: right, other.case ?: case)
}

/** One gesture-table entry: device 1 left, 2 right, 4 both; button 6 = call controls. */
data class Gesture(val device: Int, val button: Int, val action: Int, val function: Int) {
    fun bytes() = byteArrayOf(device.toByte(), button.toByte(), action.toByte(), function.toByte())
}

object Gestures {
    const val LEFT = 1
    const val RIGHT = 2
    const val CALL_BUTTON = 6
    const val TOUCH_AND_HOLD = 4
    const val CYCLE_NOISE = 8

    val actionOrder = listOf(1, 2, 3, 4, 5, 6)

    val actions = mapOf(
        1 to R.string.action_single_tap,
        2 to R.string.action_double_tap,
        3 to R.string.action_triple_tap,
        4 to R.string.action_touch_and_hold,
        5 to R.string.action_slide,
        6 to R.string.action_long_hold,
    )

    val functions = mapOf(
        0 to R.string.fn_nothing,
        1 to R.string.fn_play_pause,
        3 to R.string.fn_voice_assistant,
        5 to R.string.fn_previous,
        6 to R.string.fn_next,
        7 to R.string.fn_volume,
        8 to R.string.fn_cycle_noise,
        10 to R.string.fn_change_track,
        11 to R.string.fn_volume_up,
        12 to R.string.fn_volume_down,
        13 to R.string.fn_switch_devices,
        17 to R.string.fn_game_mode,
        28 to R.string.fn_decline_call,
        29 to R.string.fn_answer_end_call,
    )

    /** Functions offered per action (Buds 4 menus as used by OpenBuds). */
    val menus = mapOf(
        1 to listOf(0, 1),
        2 to listOf(0, 1, 5, 6, 3, 17),
        3 to listOf(0, 5, 6, 3, 17),
        4 to listOf(0, 8),
        5 to listOf(0, 7, 10),
    )

    val callMenus = mapOf(2 to listOf(0, 29), 6 to listOf(0, 28))
}

data class Preset(val id: Int, val name: String?)

object Presets {
    /** Built-in presets; their names come from string resources. */
    val builtIn = listOf(0 to R.string.eq_balanced, 1 to R.string.eq_serenade, 2 to R.string.eq_bass)
}

data class HostDevice(val name: String, val connected: Boolean, val thisDevice: Boolean, val playing: Boolean)

/** Feature switches (ids for FEATURES / SET_SWITCH). */
enum class Feature(val id: Int, @StringRes val titleRes: Int, @StringRes val descriptionRes: Int) {
    WEAR_DETECTION(4, R.string.feature_wear_detection, R.string.feature_wear_detection_desc),
    SMART_VOLUME(28, R.string.feature_smart_volume, R.string.feature_smart_volume_desc),
    GAME_MODE(6, R.string.feature_game_mode, R.string.feature_game_mode_desc),
    DUAL_CONNECTION(17, R.string.feature_dual_connection, R.string.feature_dual_connection_desc),
    BASS_WAVE(29, R.string.feature_bass_wave, R.string.feature_bass_wave_desc),
    SPATIAL(27, R.string.feature_spatial, R.string.feature_spatial_desc),
}

enum class FitResult { GOOD, AVERAGE, POOR, NOT_MEASURED }

val CODECS = mapOf(
    1 to "SBC",
    2 to "AAC",
    3 to "LDAC",
    4 to "aptX",
    5 to "aptX HD",
    6 to "aptX Adaptive",
    7 to "LHDC",
    8 to "LHDC V5",
)
