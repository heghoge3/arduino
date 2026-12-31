package com.vabugeode.app.log

import com.vabugeode.app.protocol.LogMsg
import com.vabugeode.app.protocol.Proto

/** SYS boots includes one cold start. Never add normal sleep exits to NVS reset counts. */
internal data class CardWakes(val timer: Long, val buttons: Long, val motion: Long) : java.io.Serializable {
    val total get() = timer + buttons + motion
}

internal class WakeBlock {
    private var step = 0
    private var boots = 0L
    private var time = 0L
    var result: CardWakes? = null
        private set

    fun accept(row: LogMsg?) {
        if (row == null) {
            step = 0
            return
        }
        val sys = row.module == 0
        val power = row.module == 1
        val text = row.text
        if (sys && (text.startsWith("ST ") || text.startsWith("включение #") || text.startsWith("сброс ["))) {
            step = 0
            result = null
        }
        if (sys && text.startsWith("SYS heap=")) {
            result = null
            time = row.timeUtc
            boots = bootCount.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            step = if (boots in 1..0xffff_ffffL && text.toByteArray().size < Proto.MAX_LOG_TEXT) 1 else 0
            return
        }
        if (step == 0) return
        // At a second boundary the final row can be stamped one second later.
        if (row.timeUtc - time !in 0L..1L) {
            step = 0
            return
        }
        val ok = when (step) {
            1 -> sys && text.startsWith("ERR ")
            2 -> power && text.startsWith("CAMP light=")
            3 -> power && text.startsWith("CAMP polls ")
            4 -> power && text.startsWith("DEEP ok=")
            5 -> {
                if (sys) wakeFields.find(text)?.destructured?.let { (timer, buttons, motion) ->
                    val value = CardWakes(timer.toLong(), buttons.toLong(), motion.toLong())
                    if (value.total + 1 == boots) result = value
                }
                false
            }
            else -> false
        }
        step = if (ok) step + 1 else 0
    }

    private companion object {
        val bootCount = Regex(""" boots=(\d{1,10})$""")
        val wakeFields = Regex("""^WAKE timer=(\d{1,10}) btn=(\d{1,10}) motion=(\d{1,10}) ble=""")
    }
}
