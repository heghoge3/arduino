package com.vabugeode.app.ui

import com.vabugeode.app.model.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkDisplayTest {
    @Test fun connectionAloneDoesNotPromiseLiveReadings() {
        val waiting = linkDisplay(LinkState.CONNECTED, fresh = false, syncing = false)
        assertEquals(LinkDisplay.WAITING, waiting)
        assertEquals("Ожидаем данные", waiting.title)
        assertEquals(LinkDisplay.LIVE, linkDisplay(LinkState.CONNECTED, fresh = true, syncing = false))
    }

    @Test fun logTrafficCanContinueWithoutStatus() {
        for (fresh in listOf(true, false)) {
            assertEquals(LinkDisplay.SYNCING, linkDisplay(LinkState.CONNECTED, fresh, syncing = true))
        }
        assertEquals(LinkDisplay.WAITING, linkDisplay(LinkState.CONNECTED, fresh = false, syncing = false))
    }

    @Test fun oldTransferAndStatusDoNotMaskLinkLoss() {
        val offline = linkDisplay(LinkState.DISCONNECTED, fresh = true, syncing = true)
        assertEquals(LinkDisplay.OFFLINE, offline)
        assertNull(offline.lamp)
        assertEquals(LinkDisplay.CONNECTING, linkDisplay(LinkState.CONNECTING, fresh = true, syncing = true))
    }
}
