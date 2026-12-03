package com.zenstream.zenstreammobile.data

/** Estimates the server's epoch time from this device's monotonic elapsed clock. */
internal class SyncplayClock(
    wallTimeMillis: () -> Long,
    private val elapsedRealtimeMillis: () -> Long,
) {
    private data class Probe(val clientSentAt: Double, val elapsedAt: Long)

    private data class Sample(val rttSeconds: Double, val receivedAt: Long)

    private val clientAnchorElapsed = elapsedRealtimeMillis()
    private val clientAnchorEpoch = wallTimeMillis() / 1_000.0
    private var serverAnchorElapsed = clientAnchorElapsed
    private var serverAnchorEpoch = clientAnchorEpoch
    private var connectionGeneration: Long? = null
    private var pending: Probe? = null
    private var best: Sample? = null

    @Synchronized
    fun serverNow(): Double =
        serverAnchorEpoch + (elapsedRealtimeMillis() - serverAnchorElapsed) / 1_000.0

    @Synchronized
    fun onConnectionOpened(generation: Long) {
        val current = connectionGeneration
        if (current != null && generation <= current) return
        connectionGeneration = generation
        pending = null
        // Keep projecting the previous estimate until the replacement replies,
        // but don't let the previous connection's best RTT gate this one.
        best = null
    }

    @Synchronized
    fun beginProbe(generation: Long): Double? {
        if (generation != connectionGeneration) return null
        val elapsed = elapsedRealtimeMillis()
        // Keep the existing epoch-seconds echo on the wire. Never resample the
        // wall clock: manual time changes must not affect probe timing.
        val clientSentAt = clientAnchorEpoch + (elapsed - clientAnchorElapsed) / 1_000.0
        pending = Probe(clientSentAt, elapsed)
        return clientSentAt
    }

    @Synchronized
    fun onReply(
        generation: Long,
        clientSentAt: Double,
        serverReceivedAt: Double,
        serverSentAt: Double,
    ) {
        if (generation != connectionGeneration) return
        val probe = pending ?: return
        if (
            clientSentAt != probe.clientSentAt ||
                !serverReceivedAt.isFinite() ||
                !serverSentAt.isFinite() ||
                serverSentAt < serverReceivedAt
        )
            return
        val receivedAt = elapsedRealtimeMillis()
        val elapsed = receivedAt - probe.elapsedAt
        pending = null
        if (elapsed !in 0..<MAX_SAMPLE_AGE_MILLIS) return
        val rtt = (elapsed / 1_000.0 - (serverSentAt - serverReceivedAt)).coerceAtLeast(0.0)
        val previous = best
        if (
            previous == null ||
                rtt <= previous.rttSeconds ||
                receivedAt - previous.receivedAt >= MAX_SAMPLE_AGE_MILLIS
        ) {
            best = Sample(rtt, receivedAt)
            serverAnchorElapsed = receivedAt
            serverAnchorEpoch = serverSentAt + rtt / 2.0
        }
    }

    private companion object {
        const val MAX_SAMPLE_AGE_MILLIS = 120_000L
    }
}
