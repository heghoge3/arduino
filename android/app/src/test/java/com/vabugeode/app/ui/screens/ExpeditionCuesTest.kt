package com.vabugeode.app.ui.screens

import com.vabugeode.app.protocol.HikeStateMsg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpeditionCuesTest {
    private val active = CueSnapshot(HikeStateMsg.ACTIVE, 7L, true)
    private val paused = active.copy(recording = false)
    private val ended = paused.copy(phase = HikeStateMsg.ENDED)

    @Test
    fun firstSnapshotReconnectAndDuplicateUpdatesAreSilent() {
        assertNull(cueFor(null, active))
        assertNull(cueFor(active, null))
        assertNull(cueFor(active, active))
        assertNull(cueFor(active, ended.copy(hike = 3)))
        assertNull(cueFor(active, paused.copy(hike = 9)))
        assertNull(cueFor(ended, ended))
    }

    @Test
    fun recordingTransitionsUseDistinctCues() {
        assertEquals(HikeCue.START, cueFor(ended, active.copy(hike = 8)))
        assertEquals(HikeCue.PAUSE, cueFor(active, paused))
        assertEquals(HikeCue.RESUME, cueFor(paused, active))
        assertEquals(HikeCue.FINISH, cueFor(paused, ended))
        assertEquals(HikeCue.FINISH, cueFor(active, ended))
        assertEquals(HikeCue.RESUME, cueFor(paused.copy(phase = HikeStateMsg.RECOVERY), active))
    }
}
