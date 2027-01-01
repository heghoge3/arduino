package com.vabugeode.app.log

import com.vabugeode.app.protocol.LogMsg

/** One completed main-loop interval. Timestamp is when the firmware noticed the delay. */
internal data class LoopDelay(
    val totalMs: Long,
    val utc: Long?,
    val trusted: Boolean,
    val stage: String? = null,
    val stageMs: Long? = null,
) : java.io.Serializable {
    companion object {
        private val event = Regex("""цикл стоял (\d{1,10}) мс(?: \| ([A-Z]{2,5}) (\d{1,10}))?""")
        private val known = setOf("FRONT", "SENSE", "TICK", "POINT", "LOG", "LCD", "CMD", "SYNC", "CARD", "BLE", "USB", "IDLE")
        fun parse(row: LogMsg): LoopDelay? {
            if (row.module != 0 || !row.text.startsWith("цикл стоял ")) return null
            val (_, total, tag, duration) = event.matchEntire(row.text)?.groupValues ?: return null
            val ms = total.toLong().takeIf { it in 2001L..0xffff_ffffL } ?: return null
            val span = duration.toLongOrNull()?.takeIf { it in 1..ms && tag in known }
            return LoopDelay(ms, row.timeUtc.takeIf { it > 0L }, row.timeOk, tag.takeIf { span != null }, span)
        }
    }
}
