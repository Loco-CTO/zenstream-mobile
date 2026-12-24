package com.zenstream.zenstreammobile.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {
    @Test
    fun ignoresDuplicateSubmissionsBeforeAndDuringTheRequest() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val completion = CompletableDeferred<Unit>()
            val attempts = mutableListOf<String>()
            val viewModel = LoginViewModel { username, _ ->
                attempts += username
                completion.await()
            }

            viewModel.updateUsername(" fixture-user ")
            viewModel.login("fixture-password")
            assertTrue(viewModel.uiState.value.busy)
            viewModel.login("fixture-password")
            runCurrent()
            viewModel.login("fixture-password")
            runCurrent()
            assertEquals(listOf("fixture-user"), attempts)

            completion.complete(Unit)
            runCurrent()
            assertFalse(viewModel.uiState.value.busy)
            assertEquals(" fixture-user ", viewModel.uiState.value.username)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
