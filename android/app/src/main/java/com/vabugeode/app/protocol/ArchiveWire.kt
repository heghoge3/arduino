package com.vabugeode.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object ArchiveWire {
    const val LIST = 1
    const val PAGE = 2
    const val END = 3
    const val VERIFIED = 4
    const val DELETE = 5
    const val LIST_FAILED = 4
    const val PAGE_SIZE = 32
    data class Request(val op: Int, val token: Long, val hike: Long, val arg: Long)
    data class Reply(val op: Int, val token: Long, val hike: Long, val body: ByteBuffer)
    private fun header(size: Int, op: Int, token: Long, hike: Long, type: Int = 12) =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            require(token in 1..0xffffffffL && hike in 0..0xffffffffL)
            put(2).put(type.toByte()).put(op.toByte()).putInt(token.toInt()).putInt(hike.toInt())
        }
    fun request(op: Int, token: Long, hike: Long, arg: Long = 0) =
        header(15, op, token, hike, 32).putInt(arg.toInt()).array()
    fun parseRequest(bytes: ByteArray): Request? {
        if (bytes.size != 15 || bytes[0].toInt()!=2 || bytes[1].toInt()!=32) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.position(2)
        return Request(b.u8(), b.u32(), b.u32(), b.u32()).takeIf { it.token != 0L }
    }
    fun reply(bytes: ByteArray): Reply? {
        if (bytes.size < 11 || bytes[0].toInt()!=2 || bytes[1].toInt()!=12) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.position(2)
        return Reply(b.u8(), b.u32(), b.u32(), b)
    }
    fun entry(token: Long, hike: Long, state: Int, endedAt: Long=0, revision: Long=0,
              points: Int=0, marks: Int=0, lowSpace: Int=0) =
        header(29, LIST, token, hike).put(state.toByte()).putInt(endedAt.toInt()).putInt(revision.toInt())
            .putInt(points).putInt(marks).put(lowSpace.toByte()).array()
    fun record(token: Long, hike: Long, index: Int, raw: ByteArray) =
        header(15 + raw.size, PAGE, token, hike).putInt(index).put(raw).array()
    fun end(token: Long, hike: Long, start: Int, count: Int, crc: Long, status: Int=0) =
        header(21, END, token, hike).putInt(start).put(count.toByte()).putInt(crc.toInt()).put(status.toByte()).array()
    fun status(op: Int, token: Long, hike: Long, status: Int) =
        header(12, op, token, hike).put(status.toByte()).array()
}

internal fun ByteBuffer.u32() = int.toLong() and 0xffffffffL
internal fun ByteBuffer.u8() = get().toInt() and 255
