package io.github.kusznier.buds4

import java.util.UUID

/**
 * OnePlus Buds 4 control protocol over the 079A GATT service.
 *
 * Frame: AA | total length (LEB128, counts every byte after itself) | 00 00 | command (LE16) | seq |
 * payload length (LE16) | payload. A reply sets bit 15 of the command and echoes seq; unsolicited
 * events use command 0x0204. Command and payload facts come from OpenBuds / QuickBuds captures.
 */
object Protocol {
    val SERVICE: UUID = UUID.fromString("0000079a-d102-11e1-9b23-00025b00a5a5")
    val WRITE_CHAR: UUID = UUID.fromString("0100079a-d102-11e1-9b23-00025b00a5a5")
    val NOTIFY_CHAR: UUID = UUID.fromString("0200079a-d102-11e1-9b23-00025b00a5a5")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val REPLY = 0x8000

    const val HANDSHAKE = 0x0100
    const val IDENTITY = 0x0103
    const val FIRMWARE = 0x0105
    const val BATTERY = 0x0106
    const val GESTURES = 0x0108
    const val WEARING = 0x0109
    const val READ_STATE = 0x010C
    const val FEATURES = 0x010D
    const val EQ = 0x010F
    const val DEVICES = 0x0112
    const val CODEC = 0x0114
    const val CUSTOM_PRESETS = 0x0122
    const val BASS = 0x0124
    const val PROMPT_VOLUME = 0x0130
    const val EVENTS_OFFERED = 0x0200
    const val EVENT = 0x0204
    const val SUBSCRIBE = 0x0205
    const val FIND = 0x0400
    const val SET_GESTURES = 0x0401
    const val SET_SWITCH = 0x0403
    const val SET_NOISE = 0x0404
    const val FIT_TEST = 0x0405
    const val SET_EQ = 0x0406
    const val DUAL_FOLLOW_UP = 0x0413
    const val SET_BASS = 0x041B
    const val SET_PROMPT_VOLUME = 0x0427
    const val EQ_EVENT = 0x0504

    /** READ_STATE / SET_NOISE selectors: [kind, 1, ...]. */
    const val STATE_NOISE = 1
    const val STATE_HOLD_CYCLE = 2

    /** Event types (first payload byte of 0x0204). */
    const val EVENT_BATTERY = 1
    const val EVENT_WEARING = 2
    const val EVENT_NOISE = 3
    const val EVENT_FIT = 4
    const val EVENT_GAME_MODE = 5
    const val EVENT_DEVICES = 6

    /** Status byte in write replies. */
    const val STATUS_OK = 0
    const val STATUS_NOT_WORN = 14

    /** Feature ids read with FEATURES and written with SET_SWITCH. */
    val FEATURE_QUERY = listOf(5, 4, 11, 17, 24, 6, 27, 29, 28)

    fun encode(command: Int, seq: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        var size = 7 + payload.size
        val length = mutableListOf<Byte>()
        do {
            val low = size and 0x7F
            size = size ushr 7
            length += (low or (if (size != 0) 0x80 else 0)).toByte()
        } while (size != 0)
        val header = byteArrayOf(0xAA.toByte()) + length.toByteArray() + byteArrayOf(
            0x00,
            0x00,
            (command and 0xFF).toByte(),
            ((command shr 8) and 0xFF).toByte(),
            seq.toByte(),
            (payload.size and 0xFF).toByte(),
            ((payload.size shr 8) and 0xFF).toByte(),
        )
        return header + payload
    }

    /** Little-endian bytes with no trailing zero bytes (at least one byte). */
    fun minimalLe(value: Int): ByteArray {
        val out = mutableListOf<Byte>()
        var v = value
        do {
            out += (v and 0xFF).toByte()
            v = v ushr 8
        } while (v != 0)
        return out.toByteArray()
    }

    fun le(bytes: ByteArray, from: Int): Int {
        var value = 0
        for (i in from until minOf(bytes.size, from + 4)) {
            value = value or ((bytes[i].toInt() and 0xFF) shl (8 * (i - from)))
        }
        return value
    }

    fun hex(text: String): ByteArray {
        val clean = text.replace("0x", "", ignoreCase = true).filter { it.isLetterOrDigit() }
        require(clean.length % 2 == 0) { "Odd number of hex digits" }
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}

class Frame(
    val command: Int,
    val seq: Int,
    val payload: ByteArray,
    val raw: ByteArray,
) {
    fun isReplyTo(command: Int, seq: Int): Boolean =
        this.command == (command or Protocol.REPLY) && this.seq == seq
}

/**
 * Rebuilds frames from notifications: a frame may span several notifications and one notification
 * may hold several frames. Bytes that cannot start a frame are skipped.
 */
class FrameAssembler(private val log: (String) -> Unit) {
    private var buffer = ByteArray(0)

    fun feed(data: ByteArray): List<Frame> {
        if (buffer.size + data.size > MAX_BUFFER) {
            log("Receive buffer overflow, dropping ${buffer.size} B")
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
            var size = 0
            var count = 0
            var complete = false
            var i = 1
            while (i < buffer.size && i <= 3) {
                val b = buffer[i].toInt() and 0xFF
                size = size or ((b and 0x7F) shl (7 * count))
                count++
                if (b and 0x80 == 0) {
                    complete = true
                    break
                }
                i++
            }
            if (!complete) {
                if (buffer.size >= 4) {
                    buffer = buffer.copyOfRange(1, buffer.size)
                    continue
                }
                break
            }
            if (size < 7 || size > MAX_FRAME) {
                buffer = buffer.copyOfRange(1, buffer.size)
                continue
            }
            val prefix = 1 + count
            val total = prefix + size
            if (buffer.size < total) break
            val bytes = buffer.copyOfRange(0, total)
            buffer = buffer.copyOfRange(total, buffer.size)
            val payloadLength = (bytes[prefix + 5].toInt() and 0xFF) or ((bytes[prefix + 6].toInt() and 0xFF) shl 8)
            if (payloadLength != size - 7) {
                log("Inconsistent frame length: ${bytes.toHex()}")
                continue
            }
            frames += Frame(
                command = (bytes[prefix + 2].toInt() and 0xFF) or ((bytes[prefix + 3].toInt() and 0xFF) shl 8),
                seq = bytes[prefix + 4].toInt() and 0xFF,
                payload = bytes.copyOfRange(prefix + 7, total),
                raw = bytes,
            )
        }
        return frames
    }

    fun reset() {
        buffer = ByteArray(0)
    }

    private companion object {
        const val MAX_BUFFER = 65_536
        const val MAX_FRAME = 8_192
    }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF
