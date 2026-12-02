package com.zenstream.zenstreammobile.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Overlap independent reads without allowing playback to outrun the watch-history gate. */
internal suspend fun <T> loadVideoStartupPreferences(
    loadWatchHistoryEnabled: suspend () -> Boolean,
    loadPlaybackPreference: suspend () -> T,
): Pair<Boolean, T> = coroutineScope {
    val history = async { loadWatchHistoryEnabled() }
    val playback = loadPlaybackPreference()
    history.await() to playback
}
