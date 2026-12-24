package com.zenstream.zenstreammobile.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvSourceQueueTest {
    @Test
    fun rapidReplacementWaitsForTheOldFileAndSkipsSupersededLoads() {
        val events = mutableListOf<String>()
        val q = MpvSourceQueue { events += "stop" }
        q.replace { events += "local" }
        q.onStart()
        assertTrue(q.started)
        q.stop { events += "close local" }
        q.replace { events += "obsolete" }
        q.replace { events += "stream" }
        q.onStart()
        assertFalse(q.started)
        assertEquals(listOf("local", "stop"), events)
        q.onEnd()
        assertEquals(listOf("local", "stop", "close local", "stream"), events)
        assertFalse(q.started)
        q.onStart()
        assertTrue(q.started)
    }

    @Test
    fun teardownReleasesLeasesOnceAndNeverStartsWaitingFile() {
        var closes = 0
        val q = MpvSourceQueue {}
        q.replace {}
        q.stop { closes++ }
        q.replace { error("disposed session") }
        assertEquals(0, closes)
        q.destroyed()
        q.onEnd()
        q.onStart()
        q.destroyed()
        assertEquals(1, closes)
        assertFalse(q.started)
    }

    @Test
    fun endedOrUnopenedFileCanBeClosedImmediately() {
        var closes = 0
        val q = MpvSourceQueue { error("unnecessary stop") }
        q.stop { closes++ }
        q.replace {}
        q.onStart()
        q.onEnd()
        q.stop { closes++ }
        assertEquals(2, closes)
    }
}
