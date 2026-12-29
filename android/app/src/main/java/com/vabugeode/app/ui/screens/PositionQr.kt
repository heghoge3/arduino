package com.vabugeode.app.ui.screens

import java.util.Locale
import kotlin.math.abs

/** A single local payload. No name, identifier, time, altitude or web redirect. */
internal class PositionQr private constructor(val uri: String, private val dark: BooleanArray) {
    operator fun get(x: Int, y: Int) = dark[y * SIZE + x]

    companion object {
        const val SIZE = 29
        const val MARGIN = 4

        fun at(lat: Double, lon: Double): PositionQr? {
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val point = String.format(Locale.US, "geo:%.7f,%.7f", lat, lon).replace("-0.0000000", "0.0000000")
            if (point == "geo:0.0000000,0.0000000") return null
            return PositionQr(point, QrGrid().encode(point))
        }
    }
}

// ISO/IEC 18004 model 2, version 3-Q. Only byte mode, ASCII and one fixed size.
// The longest supported geo: URI is 28 bytes. Two blocks each hold 17 data + 18 parity bytes.
private class QrGrid {
    private val n = PositionQr.SIZE
    private val modules = BooleanArray(n * n)
    private val fixed = BooleanArray(n * n)

    private fun set(x: Int, y: Int, black: Boolean) {
        if (x !in 0 until n || y !in 0 until n) return
        fixed[y * n + x] = true
        modules[y * n + x] = black
    }

    private fun finder(cx: Int, cy: Int) {
        for (dy in -4..4) for (dx in -4..4) {
            val r = maxOf(abs(dx), abs(dy))
            set(cx + dx, cy + dy, r != 2 && r != 4)
        }
    }

    private fun format(mask: Int) {
        val data = 24 or mask // Q = 11
        var check = data shl 10
        for (i in 14 downTo 10) if (check and (1 shl i) != 0) check = check xor (0x537 shl (i - 10))
        val word = ((data shl 10) or check) xor 0x5412
        fun bit(i: Int) = word and (1 shl i) != 0
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6))
        set(8, 8, bit(7))
        set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(n - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, n - 15 + i, bit(i))
        set(8, n - 8, true)
    }

    fun encode(uri: String): BooleanArray {
        val bytes = packet(uri)
        finder(3, 3)
        finder(n - 4, 3)
        finder(3, n - 4)
        for (i in 8 until n - 8) {
            set(i, 6, i % 2 == 0)
            set(6, i, i % 2 == 0)
        }
        for (dy in -2..2) for (dx in -2..2) {
            set(22 + dx, 22 + dy, maxOf(abs(dx), abs(dy)) != 1)
        }
        format(0)
        var lowest = Int.MAX_VALUE
        val chosen = BooleanArray(n * n)
        for (mask in 0..7) {
            format(mask)
            var cursor = 0
            var up = true
            var col = n - 1
            while (col > 0) {
                if (col == 6) col--
                for (row in 0 until n) {
                    val y = if (up) n - row - 1 else row
                    for (x in col downTo col - 1) {
                        val index = y * n + x
                        if (fixed[index]) continue
                        val bit = if (cursor >= bytes.size * 8) false
                            else bytes[cursor / 8] and (128 shr (cursor % 8)) != 0
                        modules[index] = bit xor maskAt(mask, x, y)
                        cursor++
                    }
                }
                col -= 2
                up = !up
            }
            check(cursor == bytes.size * 8 + 7)
            val score = penalty()
            if (score < lowest) {
                lowest = score
                modules.copyInto(chosen)
            }
        }
        return chosen
    }

    private fun maskAt(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (x / 3 + y / 2) % 2 == 0
        5 -> (x * y) % 6 == 0
        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
    }

    private fun penalty(): Int {
        var score = 0
        for (dir in 0..1) for (j in 0 until n) {
            var run = 0
            var history = 0
            for (i in 0 until n) {
                val bit = if (modules[if (dir == 0) j * n + i else i * n + j]) 1 else 0
                run = if (history and 1 == bit) run + 1 else 1
                if (run == 5) score += 3 else if (run > 5) score++
                history = ((history shl 1) or bit) and 2047
                if (i >= 10 && (history == 0x5d0 || history == 0x05d)) score += 40
            }
        }
        for (y in 1 until n) for (x in 1 until n) {
            val i = y * n + x
            val a = modules[i]
            if (a == modules[i - n] && a == modules[i - 1] && a == modules[i - n - 1]) score += 3
        }
        return score + 10 * (abs(modules.count { it } * 20 - 10 * modules.size) / modules.size)
    }

    private fun packet(uri: String): IntArray {
        require(uri.length <= 32 && uri.all { it.code < 128 })
        val data = IntArray(34)
        var offset = 0
        fun append(value: Int, width: Int) {
            for (i in width - 1 downTo 0) {
                val k = offset++
                data[k / 8] = data[k / 8] or (((value shr i) and 1) shl (7 - k % 8))
            }
        }
        append(4, 4)
        append(uri.length, 8)
        uri.forEach { append(it.code, 8) }
        append(0, 4)
        for (i in offset / 8 until data.size) data[i] = if ((i - offset / 8) % 2 == 0) 236 else 17
        val first = block(data, 0)
        val second = block(data, 17)
        return IntArray(70) { if (it % 2 == 0) first[it / 2] else second[it / 2] }
    }

    // QR Reed–Solomon parity over the standard 0x11d field.
    private fun multiply(left: Int, right: Int): Int {
        var acc = 0
        for (i in 7 downTo 0) {
            acc = acc shl 1
            if (acc >= 256) acc = acc xor 0x11d
            if (right and (1 shl i) != 0) acc = acc xor left
        }
        return acc
    }

    private fun block(data: IntArray, start: Int): IntArray {
        val generator = IntArray(19)
        generator[0] = 1
        var root = 1
        for (degree in 1..18) {
            for (j in degree downTo 1) generator[j] = generator[j] xor multiply(generator[j - 1], root)
            root = multiply(root, 2)
        }
        val block = data.copyOfRange(start, start + 17).copyOf(35)
        for (i in 0..16) {
            val coefficient = block[i]
            for (j in 1..18) block[i + j] = block[i + j] xor multiply(generator[j], coefficient)
        }
        data.copyInto(block, 0, start, start + 17)
        return block
    }
}
