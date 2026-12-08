package com.zenstream.zenstreammobile.ui

import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zenstream.zenstreammobile.data.AppUpdate
import com.zenstream.zenstreammobile.data.CatalogApi
import com.zenstream.zenstreammobile.data.CatalogRepository
import com.zenstream.zenstreammobile.data.SessionStore
import com.zenstream.zenstreammobile.data.UpdateChannel
import com.zenstream.zenstreammobile.data.UpdateSource
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppViewModelUpdateTest {
    @Test
    fun manualCheckUsesTheSavedChannelAndClearsThePreviousChannelResult() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SessionStore(context, dataStoreName = "update-check-${UUID.randomUUID()}")
        val repository = CatalogRepository(CatalogApi(), store)
        val requests = Channel<UpdateChannel>(Channel.UNLIMITED)
        val cancellations = Channel<UpdateChannel>(Channel.UNLIMITED)
        val responses = Channel<Result<AppUpdate?>>(Channel.UNLIMITED)
        val source =
            object : UpdateSource {
                override suspend fun checkForUpdate(channel: UpdateChannel): AppUpdate? {
                    requests.send(channel)
                    try {
                        return responses.receive().getOrThrow()
                    } finally {
                        if (!currentCoroutineContext().isActive) cancellations.trySend(channel)
                    }
                }
            }
        val candidate =
            AppUpdate(
                "1.12.0-rc.3",
                "https://example.invalid/release",
                "https://example.invalid/app.apk",
            )
        store.saveCheckForUpdatesOnStartup(false)
        repository.saveUpdateChannel(UpdateChannel.PREVIEW)
        val model = AppViewModel(repository, source)

        try {
            withTimeout(10_000) {
                model.checkForUpdatesManually()
                assertEquals(UpdateChannel.PREVIEW, requests.receive())
                responses.send(Result.success(candidate))
                val preview =
                    model.uiState.first {
                        it.appUpdateCheckStatus == AppUpdateCheckStatus.UPDATE_AVAILABLE
                    }
                assertEquals(candidate, preview.availableUpdate)

                model.checkForUpdatesManually()
                assertEquals(UpdateChannel.PREVIEW, requests.receive())
                repository.saveUpdateChannel(UpdateChannel.STABLE)
                assertEquals(UpdateChannel.PREVIEW, cancellations.receive())
                val switched =
                    model.uiState.first {
                        it.appUpdateCheckStatus == AppUpdateCheckStatus.NOT_CHECKED
                    }
                assertNull(switched.availableUpdate)

                model.checkForUpdatesManually()
                assertEquals(UpdateChannel.STABLE, requests.receive())
                responses.send(Result.failure(IOException("Update service unavailable")))
                model.uiState.first { it.appUpdateCheckStatus == AppUpdateCheckStatus.FAILED }

                model.checkForUpdatesManually()
                assertEquals(UpdateChannel.STABLE, requests.receive())
                responses.send(Result.success(null))
                val retried =
                    model.uiState.first {
                        it.appUpdateCheckStatus == AppUpdateCheckStatus.UP_TO_DATE
                    }
                assertNull(retried.availableUpdate)
            }
        } finally {
            model.viewModelScope.cancel()
            requests.cancel()
            cancellations.cancel()
            responses.cancel()
        }
    }
}
