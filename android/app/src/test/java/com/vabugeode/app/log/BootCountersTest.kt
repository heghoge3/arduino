package com.vabugeode.app.log

import com.vabugeode.app.protocol.Codec
import com.vabugeode.app.protocol.LogMsg
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class BootCountersTest {
    private val header = "включение #101: питание (код 1), прошивка 0.1.64, ESP"
    private val totals = "перезагрузки: питание 53, сбой 0, сторож 0, про"
    private val txt = """ПОЛИМЕР · ESP32-S3
Всего включений   4302
Подача питания   4254
Просадка питания   2
Сбой прошивки   нет записи
Сторожевой таймер прерываний   нет записи
Сторожевой таймер задачи   нет записи
Другой сторожевой таймер   нет записи
Программный сброс   10
Выход из глубокого сна при холодной инициализации   нет записи
Неизвестная причина   36
Внешний сброс   нет записи
SDIO   нет записи"""
    private fun log(vararg messages: String) = messages.joinToString("\n") { "2026-12-28 14:33:58 +0 I SYS $it" }
    private fun read(s: String) = try { BootCounters.read(s.byteInputStream()) } catch (_: CardLog.Unknown) { null }
    private val before = BootCounters(101,53,0,0,null)

    @Test fun truncatedHistoricalTotalsNeverInventZerosForTheMissingFields() {
        assertEquals(before,read(log(header,totals)))
        for (sample in listOf(txt, "\uFEFF" + txt.replace("\n","\r\n") + "\r\n")) {
            val after = requireNotNull(read(sample))
            assertEquals(BootCounters(4302,4254,null,null,2),after)
            val diff = requireNotNull(before.until(after))
            assertEquals(BootChange(101,4302,4201,null,null,null),diff)
            assertEquals(4201L,diff.total)
        }
    }
    @Test fun oneByteChunksAndLargeBinaryFilesRoundTrip() {
        val binary = List(70) { i ->
            val payload = Codec.encode(LogMsg(i.toLong(),1798598347L,100,2,true,0,
                when(i) { 0 -> header; 1 -> totals; else -> "ST mode=2 rec=1" }))
            ByteArray(100).apply { this[0] = payload.size.toByte(); payload.copyInto(this,1) }
        }.fold(byteArrayOf()) { a,b -> a+b }
        fun tiny(bytes: ByteArray) = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b,off,minOf(1,len))
        }
        assertEquals(before,BootCounters.read(tiny(binary)))
        assertEquals(4302L,BootCounters.read(tiny(txt.toByteArray()))?.number)
        assertNull(BootCounters.read(tiny(binary+byteArrayOf(55))))
    }
    @Test fun requireTwoAdjacentLinesFromAnIntactOrderedJournal() {
        val next = "включение #105: другое [0] 0.1.62 ROM=15"
        val compact = "пит 55 сбой 1 WDT 0 спад U 1"
        assertEquals(BootCounters(105,55,1,0,1),read(log(header,totals,next,compact)))
        for (bad in listOf(log(totals),log(header),log(header,"ST mode=1",totals),
            log(header,totals,next),log(header,totals,totals),log(next,compact,header,totals),
            log(header,totals)+"\ndamage",log(header,"пит 100 сбой 2 WDT 0 спад U 0"),
            log(header,totals,"сброс [0] 0.1.62 ROM=15"))) assertNull(bad,read(bad))
    }
    @Test fun rejectWrongFilesAndInconsistentTotals() {
        for (bad in listOf(txt.replace("4302","4294967296"),txt.replace("4254","-1"),txt.replace("SDIO","Подача питания"),
                txt.replace("4302","4301"),txt.replace("4254","нет записи"),txt.replace("ESP32-S3","ESP32"),
                txt.substringBeforeLast("\n"),txt+"\nДругое 12",txt.replace("4254","4254 всегда"))) assertNull(read(bad))
        val full = read(txt.replace("нет записи","0"))!!
        assertEquals(0L,full.watchdogs)
        assertEquals(0L,full.crashes)
    }
    @Test fun guardAgainstRolledBackCountersInEitherFile() {
        val old = before.copy(brownouts=5,watchdogs=3,crashes=3)
        assertNull(old.until(old.copy(power=52,number=110)))
        assertNull(old.until(old.copy(brownouts=0,number=110)))
        assertNull(old.until(old.copy(power=55,number=103,watchdogs=4)))
        assertNull(old.until(old.copy(number=100)))
        assertEquals(0L,old.until(old)?.total)
        assertEquals(1L,old.until(old.copy(number=102,crashes=4))?.crashes)
    }
    @Test fun manyValidDifferencesAndUnsignedBoundaries() {
        val r = kotlin.random.Random(123)
        repeat(5000) {
            val n=r.nextLong(0,0xffff_ffffL-101)
            val p=r.nextLong(0,n+1)
            val w=r.nextLong(0,n-p+1)
            val b=n-p-w
            val diff = requireNotNull(before.until(BootCounters(101+n,53+p,b,w,null)))
            assertEquals(n,diff.total)
            assertEquals(p,diff.power)
            assertEquals(b,diff.crashes)
            assertEquals(w,diff.watchdogs)
        }
        assertEquals(0xffff_ffffL-101,before.until(before.copy(number=0xffff_ffffL))?.total)
    }
}
