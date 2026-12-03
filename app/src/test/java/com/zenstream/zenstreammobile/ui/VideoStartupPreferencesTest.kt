package com.zenstream.zenstreammobile.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoStartupPreferencesTest {
    @Test
    fun languageLookupStartsWhileWatchHistoryIsPendingButStartupStillWaits() = runTest {
        val history = CompletableDeferred<Boolean>()
        val languageStarted = CompletableDeferred<Unit>()
        val startup = async {
            loadVideoStartupPreferences(
                loadWatchHistoryEnabled = { history.await() },
                loadPlaybackPreference = {
                    languageStarted.complete(Unit)
                    "preferred-audio"
                },
            )
        }
        runCurrent()
        assertTrue(languageStarted.isCompleted)
        assertFalse(startup.isCompleted)
        history.complete(false)
        assertEquals(false to "preferred-audio", startup.await())
    }

    @Test
    fun returningHistoryDoesNotSkipTheLanguagePreference() = runTest {
        val language = CompletableDeferred<String?>()
        val historyStarted = CompletableDeferred<Unit>()
        val startup = async {
            loadVideoStartupPreferences(
                loadWatchHistoryEnabled = {
                    historyStarted.complete(Unit)
                    true
                },
                loadPlaybackPreference = { language.await() },
            )
        }
        runCurrent()
        assertTrue(historyStarted.isCompleted)
        assertFalse(startup.isCompleted)
        language.complete(null)
        assertEquals(true to null, startup.await())
    }

    @Test
    fun delayedNetworkReadsTakeTheLongerDelayInsteadOfTheSum() = runTest {
        val selection =
            loadVideoStartupPreferences(
                loadWatchHistoryEnabled = {
                    delay(1_500)
                    false
                },
                loadPlaybackPreference = {
                    delay(750)
                    "preferred-audio"
                },
            )
        assertEquals(false to "preferred-audio", selection)
        assertEquals(1_500L, testScheduler.currentTime)
    }

    @Test
    fun cancellingStartupCancelsThePendingHistoryLookup() = runTest {
        val started = CompletableDeferred<Unit>()
        val exited = CompletableDeferred<Unit>()
        val history = CompletableDeferred<Boolean>()
        val startup = async {
            loadVideoStartupPreferences(
                loadWatchHistoryEnabled = {
                    started.complete(Unit)
                    try {
                        history.await()
                    } finally {
                        exited.complete(Unit)
                    }
                },
                loadPlaybackPreference = { null },
            )
        }
        runCurrent()
        assertTrue(started.isCompleted)
        startup.cancelAndJoin()
        assertTrue(exited.isCompleted)
    }
}
