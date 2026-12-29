package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.model.BazarrStatus
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BazarrAvailabilityTest {
    @Test
    fun checkingResolvesWithoutRefreshingTheDetail() = runTest {
        val requests = mutableListOf<Long>()
        val result = awaitBazarrStatus {
            requests += testScheduler.currentTime
            BazarrStatus(if (requests.size < 3) "checking" else "matched")
        }

        assertEquals("matched", result.state)
        assertEquals(listOf(0L, 1_000L, 3_000L), requests)
    }

    @Test
    fun temporaryRequestFailuresCanRecover() = runTest {
        val requests = mutableListOf<Long>()
        val result = awaitBazarrStatus {
            requests += testScheduler.currentTime
            when (requests.size) {
                1 -> throw IOException("connection closed")
                2 -> throw CatalogException(503, "temporarily unavailable")
                else -> BazarrStatus("matched")
            }
        }

        assertEquals("matched", result.state)
        assertEquals(listOf(0L, 1_000L, 3_000L), requests)
    }

    @Test
    fun terminalStatusAndAuthenticationFailureAreNotRetried() = runTest {
        var requests = 0
        val result = awaitBazarrStatus {
            requests++
            BazarrStatus("not_configured")
        }
        assertEquals("not_configured", result.state)
        assertEquals(1, requests)

        val unauthorized = CatalogException(401, "unauthorized")
        val failure =
            runCatching {
                    awaitBazarrStatus {
                        requests++
                        throw unauthorized
                    }
                }
                .exceptionOrNull()
        assertSame(unauthorized, failure)
        assertEquals(2, requests)
    }

    @Test
    fun checkingStopsAfterTheBoundedAttempts() = runTest {
        var requests = 0
        val result = awaitBazarrStatus {
            requests++
            BazarrStatus("checking")
        }

        assertEquals("checking", result.state)
        assertEquals(7, requests)
        assertEquals(31_000L, testScheduler.currentTime)
    }

    @Test
    fun leavingTheDetailCancelsPendingRetries() = runTest {
        var requests = 0
        val job = launch {
            awaitBazarrStatus {
                requests++
                BazarrStatus("checking")
            }
        }
        advanceTimeBy(500)
        job.cancelAndJoin()
        advanceTimeBy(10_000)
        assertEquals(1, requests)
    }
}
