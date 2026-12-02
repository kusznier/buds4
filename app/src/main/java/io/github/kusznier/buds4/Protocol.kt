package io.github.kusznier.buds4

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import java.util.UUID

/**
 * OnePlus/OPPO "079A" GATT protocol as observed on OnePlus Buds 4.
 *
 * Frame layout: AA | len | 00 00 | category | command | seq | payloadLen (LE16) | payload
 * where len counts every byte after the len byte. Responses set bit 0x80 on the command
 * and echo the sequence byte.
 */
object Protocol {
    val SERVICE: UUID = UUID.fromString("0000079a-d102-11e1-9b23-00025b00a5a5")
    val WRITE_CHAR: UUID = UUID.fromString("0100079a-d102-11e1-9b23-00025b00a5a5")
    val NOTIFY_CHAR: UUID = UUID.fromString("0200079a-d102-11e1-9b23-00025b00a5a5")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val CAT_SYSTEM = 0x00
    const val CAT_ANC = 0x04
    const val CAT_BATTERY = 0x06

    const val CMD_HELLO = 0x01
    const val CMD_SET = 0x04

    const val SEQ_ANC_SET = 0x42

    /** Sent verbatim, as captured from the working macOS script (trailing 0x12 included). */
    val HELLO: ByteArray = hex("AA 07 00 00 00 01 23 00 00 12")

    /** Device token from the Nord Buds 3 Pro; Buds 4 accepts it as well. */
    val REGISTER: ByteArray = hex("AA 0C 00 00 00 85 41 05 00 00 B5 50 A0 69")

    /** Battery query from the reverse-engineered script; the response format is still unknown. */
    val BATTERY_QUERY: ByteArray = hex("AA 07 00 00 06 01 25 00 00")

    /**
     * Reads "<count> (<id> <level>)*" starting at [start], or with one extra status byte before it.
     * id 1 = left, 2 = right, 3 = case (assumed); bit 7 of a level is treated as a charging flag.
     */
    fun parseLevels(p: ByteArray, start: Int): Map<Int, Int>? {
        candidates@ for (offset in listOf(start, start + 1)) {
            if (offset >= p.size) continue
            val count = p[offset].toInt() and 0xFF
            if (count == 0 || p.size != offset + 1 + 2 * count) continue
            val result = mutableMapOf<Int, Int>()
            for (i in 0 until count) {
                val id = p[offset + 1 + i * 2].toInt() and 0xFF
                val level = p[offset + 2 + i * 2].toInt() and 0x7F
                if (id !in 1..3 || level > 100) continue@candidates
                result[id] = level
            }
            return result
        }
        return null
    }

    fun frame(category: Int, command: Int, seq: Int, payload: ByteArray): ByteArray {
        val len = 7 + payload.size
        val header = byteArrayOf(
            0xAA.toByte(),
            len.toByte(),
            0x00,
            0x00,
            category.toByte(),
            command.toByte(),
            seq.toByte(),
            (payload.size and 0xFF).toByte(),
            ((payload.size shr 8) and 0xFF).toByte(),
        )
        return header + payload
    }

    /** ANC SET: AA 0A 00 00 04 04 42 03 00 01 01 <mode>. */
    fun ancSet(modeValue: Int): ByteArray =
        frame(CAT_ANC, CMD_SET, SEQ_ANC_SET, byteArrayOf(0x01, 0x01, modeValue.toByte()))

    fun hex(text: String): ByteArray {
        val clean = text.replace("0x", "", ignoreCase = true)
            .filter { it.isLetterOrDigit() }
        require(clean.length % 2 == 0) { "Odd number of hex digits" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}

enum class AncMode(
    val value: Int,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    @DrawableRes val iconRes: Int,
) {
    ANC(0x01, R.string.mode_anc, R.string.mode_anc_description, R.drawable.ic_mode_anc),
    TRANSPARENCY(0x04, R.string.mode_transparency, R.string.mode_transparency_description, R.drawable.ic_mode_transparency),
    OFF(0x02, R.string.mode_off, R.string.mode_off_description, R.drawable.ic_mode_off);

    /** Tile cycle: ANC → Transparency → Off → ANC. */
    fun next(): AncMode = when (this) {
        ANC -> TRANSPARENCY
        TRANSPARENCY -> OFF
        OFF -> ANC
    }

    companion object {
        fun fromValue(value: Int): AncMode? = entries.firstOrNull { it.value == value }
    }
}

class Frame(
    val category: Int,
    val command: Int,
    val seq: Int,
    val payload: ByteArray,
    val raw: ByteArray,
) {
    fun isResponse(category: Int, command: Int, seq: Int? = null): Boolean =
        this.category == category &&
            this.command == (command or 0x80) &&
            (seq == null || this.seq == seq)

    /** First payload byte of a response; 0 means accepted. */
    val status: Int? get() = payload.firstOrNull()?.toInt()?.and(0xFF)

    companion object {
        /** Parses every complete AA-frame in a notification; non-AA data yields nothing. */
        fun parseAll(data: ByteArray): List<Frame> {
            val frames = mutableListOf<Frame>()
            var i = 0
            while (i + 9 <= data.size && data[i] == 0xAA.toByte()) {
                val len = data[i + 1].toInt() and 0xFF
                val end = i + 2 + len
                if (end > data.size || len < 7) break
                val payloadLen = (data[i + 7].toInt() and 0xFF) or
                    ((data[i + 8].toInt() and 0xFF) shl 8)
                val payloadEnd = minOf(i + 9 + payloadLen, end)
                frames += Frame(
                    category = data[i + 4].toInt() and 0xFF,
                    command = data[i + 5].toInt() and 0xFF,
                    seq = data[i + 6].toInt() and 0xFF,
                    payload = data.copyOfRange(i + 9, payloadEnd),
                    raw = data.copyOfRange(i, end),
                )
                i = end
            }
            return frames
        }
    }
}

/**
 * Rebuilds frames that arrive split over several notifications. A new notification that starts
 * with 0xAA while a frame is still incomplete means the old one was truncated: it is dropped.
 */
class FrameAssembler(private val log: (String) -> Unit) {
    private var buffer = ByteArray(0)

    fun feed(data: ByteArray): List<Frame> {
        if (buffer.isNotEmpty() && data.isNotEmpty() && data[0] == 0xAA.toByte()) {
            log("Dropping incomplete frame (${buffer.size} B): ${buffer.toHex()}")
            buffer = ByteArray(0)
        }
        buffer += data
        val frames = mutableListOf<Frame>()
        while (buffer.isNotEmpty()) {
            if (buffer[0] != 0xAA.toByte()) {
                val next = buffer.indexOfFirst { it == 0xAA.toByte() }
                buffer = if (next < 0) ByteArray(0) else buffer.copyOfRange(next, buffer.size)
                continue
            }
            if (buffer.size < 2) break
            val total = 2 + (buffer[1].toInt() and 0xFF)
            if (buffer.size < total) break
            frames += Frame.parseAll(buffer.copyOfRange(0, total))
            buffer = buffer.copyOfRange(total, buffer.size)
        }
        return frames
    }

    fun reset() {
        buffer = ByteArray(0)
    }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
