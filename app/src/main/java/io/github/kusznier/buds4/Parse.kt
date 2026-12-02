package io.github.kusznier.buds4

/**
 * Reply and event parsers. Reply payloads start with a status byte (00 = ok); events (0x0204) do not,
 * so event bodies are passed with a 00 prepended where a reply parser is reused.
 */
object Parse {
    private fun ok(p: ByteArray, min: Int) = p.size >= min && p[0].toInt() == 0

    fun byteValue(p: ByteArray): Int? = if (p.size == 2 && p[0].toInt() == 0) p.u(1) else null

    /** "<count> (<id> <value>)*", optionally after a 00 status byte. Ids: 1 left, 2 right, 3 case. */
    private fun pairs(p: ByteArray, statusFirst: Boolean, battery: Boolean): Map<Int, Int>? {
        val offsets = if (statusFirst) listOf(1) else listOf(0, 1)
        for (offset in offsets) {
            if (offset >= p.size) continue
            if (offset == 1 && p[0].toInt() != 0) continue
            val count = p.u(offset)
            if (count > 3 || p.size != offset + 1 + 2 * count) continue
            val result = mutableMapOf<Int, Int>()
            var valid = true
            for (i in 0 until count) {
                val id = p.u(offset + 1 + i * 2)
                val value = p.u(offset + 2 + i * 2)
                if (id !in 1..3 || id in result || (battery && (value and 0x7F) > 100)) {
                    valid = false
                    break
                }
                result[id] = value
            }
            if (valid) return result
        }
        return null
    }

    fun battery(p: ByteArray, statusFirst: Boolean): Battery? {
        val map = pairs(p, statusFirst, battery = true) ?: return null
        fun level(id: Int): Level? = map[id]?.let { v ->
            val percent = v and 0x7F
            if (percent == 0) null else Level(percent, v and 0x80 != 0)
        }
        return Battery(level(1), level(2), level(3))
    }

    fun wearing(p: ByteArray): Wearing? {
        val map = pairs(p, statusFirst = false, battery = false) ?: return null
        return Wearing(map[1]?.let(::Wear), map[2]?.let(::Wear), map[3]?.let(::Wear))
    }

    /** READ_STATE [1,1] reply: 00 01 01 <raw LE>. */
    fun noiseRaw(p: ByteArray): Int? =
        if (ok(p, 4) && p.u(1) == 1 && p.u(2) == 1 && p.size <= 7) Protocol.le(p, 3) else null

    /** READ_STATE [2,1] reply: 00 02 01 <mask LE>. */
    fun holdCycleMask(p: ByteArray): Int? =
        if (ok(p, 4) && p.u(1) == 2 && p.u(2) == 1 && p.size <= 7) Protocol.le(p, 3) else null

    fun features(p: ByteArray): Map<Int, Int>? {
        if (!ok(p, 2) || p.size != 2 + p.u(1) * 2) return null
        val result = mutableMapOf<Int, Int>()
        for (i in 2 until p.size step 2) result[p.u(i)] = p.u(i + 1)
        return result
    }

    fun gestures(p: ByteArray): List<Gesture>? {
        if (!ok(p, 2) || p.u(1) > 64 || p.size != 2 + p.u(1) * 4) return null
        return (2 until p.size step 4).map { i -> Gesture(p.u(i), p.u(i + 1), p.u(i + 2), p.u(i + 3)) }
    }

    fun customPresets(p: ByteArray): List<Preset>? {
        if (!ok(p, 2) || p.u(1) > 10) return null
        var cursor = 2
        val result = mutableListOf<Preset>()
        repeat(p.u(1)) {
            if (cursor + 5 > p.size) return null
            val id = p.u(cursor + 3)
            val nameLength = p.u(cursor + 4)
            cursor += 5
            if (cursor + nameLength + 1 > p.size) return null
            val name = String(p, cursor, nameLength, Charsets.UTF_8)
            cursor += nameLength
            val bands = p.u(cursor)
            cursor += 1 + bands * 3
            if (cursor > p.size) return null
            result += Preset(id, name)
        }
        return if (cursor == p.size) result else null
    }

    fun devices(p: ByteArray): List<HostDevice>? {
        if (!ok(p, 2) || p.u(1) > 10) return null
        var cursor = 2
        val result = mutableListOf<HostDevice>()
        repeat(p.u(1)) {
            if (cursor + 10 > p.size) return null
            val length = p.u(cursor + 6)
            val state = p.u(cursor + 7)
            val flags = p.u(cursor + 8)
            val n = p.u(cursor + 9)
            if (length != 3 + n || cursor + 10 + n > p.size) return null
            val name = String(p, cursor + 10, n, Charsets.UTF_8)
            result += HostDevice(name, connected = state == 2, thisDevice = flags and 1 != 0, playing = flags and 4 != 0)
            cursor += 10 + n
        }
        return if (cursor == p.size) result else null
    }

    fun firmware(p: ByteArray): String? {
        if (!ok(p, 3)) return null
        val parts = String(p, 2, p.size - 2, Charsets.UTF_8).split(",")
        if (parts.size % 3 != 0) return null
        val versions = (parts.indices step 3)
            .filter { parts[it + 1].trim() == "2" }
            .map { parts[it + 2].trim() }
        return if (versions.isEmpty() || versions.any { v -> v.any { !it.isDigit() } }) null else versions.joinToString(".")
    }

    fun bass(p: ByteArray): Int? =
        if (p.size == 4 && p[0].toInt() == 0 && p.u(1) == 0xFB && p.u(2) == 5) p[3].toInt() else null

    /** Fit-test event body: <dev> <status> pairs; 1 good, 0 average, 6 poor. */
    fun fit(body: ByteArray): Map<Int, FitResult> {
        val result = mutableMapOf<Int, FitResult>()
        var i = 0
        while (i + 1 < body.size) {
            val side = body.u(i)
            if (side == 1 || side == 2) {
                result[side] = when (body.u(i + 1)) {
                    1 -> FitResult.GOOD
                    0 -> FitResult.AVERAGE
                    6 -> FitResult.POOR
                    else -> FitResult.NOT_MEASURED
                }
            }
            i += 2
        }
        return result
    }
}
