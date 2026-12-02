package com.zenstream.zenstreammobile.data

import com.zenstream.zenstreammobile.model.PlaybackSessionStatus

/** A short encode can finish between status polls while its published HLS remains playable. */
internal fun PlaybackSessionStatus.hasPlayablePlaylist(): Boolean =
    playlistReady && (sessionState == "ready" || sessionState == "completed")
