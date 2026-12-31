package com.vabugeode.app.data

import com.vabugeode.app.ota.OtaClient
import com.vabugeode.app.ota.startupCheck
import com.vabugeode.app.protocol.OtaBundle
import com.vabugeode.app.protocol.OtaStatus
import com.vabugeode.app.protocol.OtaWire
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

internal fun unconfirmedBoot(): OtaStatus {
    // Same version and same first four bytes in both fingerprints; only the last byte differs.
    val wire = ByteArray(143)
    wire[0] = 2
    wire[1] = OtaWire.QUERY.toByte()
    wire[6] = 19
    wire[12] = 27
    wire[36] = 64
    wire[35] = 1
    wire[30] = 64
    wire[31] = 1
    wire[40] = 24
    wire[52] = 13
    wire[54] = 43
    wire[86] = 43
    wire[117] = 1
    wire[138] = 64
    wire[139] = 1
    wire[142] = -1
    return OtaWire.decode(wire)
}

class OtaStartupTest {
    private val caps = unconfirmedBoot()

    @Test fun comparesAllBytesEvenIfVersionAndShortIdAgree() {
        val report = caps.startupCheck()!!
        assertTrue(report.message.contains("отличается"))
        assertTrue(report.installed.startsWith("0.1.64"))
        assertEquals(report.installed, report.recorded)
        assertFalse(report.recheck)
        assertEquals("0 / 255 / 27 / 851968", report.code)
        assertFalse(report.toString().contains(caps.deviceId))
    }

    @Test fun noFalseMismatchOnRollbackOrIncompleteEvidence() {
        val same = caps.copy(imageHash = caps.pendingHash.copyOf()).startupCheck()!!
        assertTrue(same.message.contains("совпадает"))
        assertTrue(same.recheck)
        val missing = caps.copy(operation = 0).startupCheck()!!
        assertEquals("нет данных", missing.recorded)
        assertTrue(missing.recheck)
        for (c in listOf(caps.copy(imageHash = ByteArray(32)), caps.copy(imageSize = 0),
            caps.copy(phase = 5), caps.copy(phase = 4), caps.copy(pendingHash = ByteArray(32)),
            caps.copy(targetRelease = 0), caps.copy(flags = 11))) {
            assertFalse(c.startupCheck()!!.message.contains("отличается"))
        }
        for (c in listOf(caps.copy(phase = 1), caps.copy(phase = 2), caps.copy(phase = 3),
            caps.copy(flags = 25), caps.copy(flags = 26), caps.copy(flags = 59, bootState = 2))) {
            assertNull(c.startupCheck())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aCheckNeverStartsWritingAndAStaleApprovalIsRefused() = runTest {
        val vectors = File("../../docs/ota-vectors.txt").readLines().map { line ->
            line.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }
        val compatible = OtaWire.decode(vectors[3])
        var response = compatible.copy(flags = 63, bootState = 2)
        val sent = mutableListOf<Int>()
        lateinit var client: OtaClient
        client = OtaClient(backgroundScope, send = {
            sent += it[1].toInt()
            client.receive(response.copy(request = OtaWire.u32(it, 2)))
            true
        }, connected = { true }, ready = { true })
        client.bundle = OtaBundle(vectors[1], vectors[2], vectors[0])
        client.deviceChanged("test")
        client.check()
        runCurrent()
        val previous = client.state.value
        assertTrue(previous.canUpdate)
        response = caps.copy(metadata = compatible.metadata, keyId = compatible.keyId, deviceId = compatible.deviceId)
        client.start(previous)
        runCurrent()
        assertFalse(client.state.value.canUpdate)
        client.check()
        runCurrent()
        assertTrue(client.state.value.text.contains("отличается"))
        assertFalse(client.state.value.offer)
        assertFalse(client.state.value.canUpdate)
        assertEquals(List(3) { OtaWire.QUERY }, sent)
        client.connection(false)
        assertNull(client.state.value.caps)
    }
}
