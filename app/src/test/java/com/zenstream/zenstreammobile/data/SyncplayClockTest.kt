package com.zenstream.zenstreammobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncplayClockTest {
    private var elapsed = 1_000L
    private var wall = 1_790_000_000_000L
    private val clock = SyncplayClock({ wall }, { elapsed })

    @Test
    fun projectedEpochAndProbeElapsedIgnoreWallClockJumps() {
        clock.onConnectionOpened(1)
        val first = clock.beginProbe(1)!!
        assertEquals(1_790_000_000.0, first, EPSILON)
        elapsed += 20
        wall += 3_600_000
        clock.onReply(1, first, 2_000.0, 2_000.0)
        assertEquals(2_000.010, clock.serverNow(), EPSILON)

        // Device elapsed time includes background/suspend time even when this
        // process does not get CPU time to schedule a probe.
        elapsed += 90_000
        wall -= 7_200_000
        assertEquals(2_090.010, clock.serverNow(), EPSILON)
        assertEquals(first + 90.020, clock.beginProbe(1)!!, EPSILON)
    }

    @Test
    fun reconnectKeepsProjectedTimeUntilItsFirstSampleEvenWithHigherRtt() {
        clock.onConnectionOpened(1)
        val first = clock.beginProbe(1)!!
        elapsed += 2
        clock.onReply(1, first, 1_000.0, 1_000.0)
        val oldEstimate = clock.serverNow()

        elapsed += 5_000
        clock.onConnectionOpened(2)
        assertEquals(oldEstimate + 5.0, clock.serverNow(), EPSILON)
        assertNull(clock.beginProbe(1))
        val replacement = clock.beginProbe(2)!!
        // An earlier generation cannot update the estimate even with the
        // replacement's echo.
        clock.onReply(1, replacement, 50_000.0, 50_000.0)
        assertEquals(oldEstimate + 5.0, clock.serverNow(), EPSILON)
        elapsed += 400
        clock.onReply(2, replacement, 1_020.0, 1_020.0)
        assertEquals(1_020.200, clock.serverNow(), EPSILON)
    }

    @Test
    fun slowerSampleIsAcceptedAfterBestRttExpiresOnSameSocket() {
        clock.onConnectionOpened(1)
        val first = clock.beginProbe(1)!!
        elapsed += 20
        clock.onReply(1, first, 1_000.0, 1_000.0)

        elapsed += 119_000
        val current = clock.beginProbe(1)!!
        elapsed += 400
        clock.onReply(1, current, 1_200.0, 1_200.0)
        assertEquals(1_119.410, clock.serverNow(), EPSILON)

        val next = clock.beginProbe(1)!!
        elapsed += 600
        clock.onReply(1, next, 1_300.0, 1_300.0)
        assertEquals(1_300.300, clock.serverNow(), EPSILON)
    }

    @Test
    fun supersededDuplicateMalformedAndAgedRepliesDoNotChangeEstimate() {
        clock.onConnectionOpened(1)
        val original = clock.beginProbe(1)!!
        elapsed += 30_000
        val recent = clock.beginProbe(1)!!
        val projected = clock.serverNow()
        clock.onReply(1, original, 4_000.0, 4_000.0)
        clock.onReply(1, recent, 4_100.0, 4_000.0)
        clock.onReply(1, recent, Double.NaN, 4_000.0)
        assertEquals(projected, clock.serverNow(), EPSILON)

        clock.onReply(1, recent, 2_000.0, 2_000.0)
        clock.onReply(1, recent, 8_000.0, 8_000.0)
        assertEquals(2_000.0, clock.serverNow(), EPSILON)
        elapsed++
        val stale = clock.beginProbe(1)!!
        elapsed += 120_000
        clock.onReply(1, stale, 9_000.0, 9_000.0)
        assertEquals(2_120.001, clock.serverNow(), EPSILON)
    }

    private companion object {
        const val EPSILON = 0.000_001
    }
}
