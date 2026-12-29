package com.zenstream.zenstreammobile.ui

import com.zenstream.zenstreammobile.data.CatalogException
import com.zenstream.zenstreammobile.model.BazarrStatus
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Bazarr may return `checking` while its connection and source probes run in the background. */
internal suspend fun awaitBazarrStatus(request: suspend () -> BazarrStatus): BazarrStatus {
    val retryDelays = listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L, 8_000L)
    var retry = 0
    while (true) {
        val status =
            try {
                request()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val retryable =
                    error is IOException ||
                        error is CatalogException &&
                            (error.statusCode in 500..599 || error.statusCode in setOf(408, 429))
                if (!retryable || retry == retryDelays.size) throw error
                null
            }
        if (status != null && (status.state != "checking" || retry == retryDelays.size)) {
            return status
        }
        delay(retryDelays[retry++])
    }
}
