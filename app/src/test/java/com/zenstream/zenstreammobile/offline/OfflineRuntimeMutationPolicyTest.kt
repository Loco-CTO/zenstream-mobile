package com.zenstream.zenstreammobile.offline

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineRuntimeMutationPolicyTest {
    @Test
    fun immediatelySyncsExplicitWatchChangesOnlyWhenOnlineAndAuthenticated() {
        assertTrue(
            shouldSynchronizeAccountMutationImmediately(
                kind = "watched",
                online = true,
                hasNewOperation = true,
                requiresSignIn = false,
            )
        )
        assertTrue(
            shouldSynchronizeAccountMutationImmediately(
                kind = "complete",
                online = true,
                hasNewOperation = true,
                requiresSignIn = false,
            )
        )
        assertFalse(
            shouldSynchronizeAccountMutationImmediately(
                kind = "watched",
                online = false,
                hasNewOperation = true,
                requiresSignIn = false,
            )
        )
        assertFalse(
            shouldSynchronizeAccountMutationImmediately(
                kind = "checkpoint",
                online = true,
                hasNewOperation = true,
                requiresSignIn = false,
            )
        )
        assertFalse(
            shouldSynchronizeAccountMutationImmediately(
                kind = "watched",
                online = true,
                hasNewOperation = true,
                requiresSignIn = true,
            )
        )
    }

    @Test
    fun fallsBackToCatalogStatePatchWhenSyncRejectsExplicitWatchState() {
        assertTrue(shouldFallbackToCatalogStateMutation("watched", "rejected"))
        assertTrue(shouldFallbackToCatalogStateMutation("unwatched", "rejected"))
        assertFalse(shouldFallbackToCatalogStateMutation("complete", "rejected"))
        assertFalse(shouldFallbackToCatalogStateMutation("watched", "applied"))
        assertFalse(shouldFallbackToCatalogStateMutation("watched", null))
        assertTrue(shouldFallbackToCatalogStateMutation("favorite", "rejected"))
        assertTrue(shouldFallbackToCatalogStateMutation("follow", "rejected"))
    }

    @Test
    fun syncsAllExplicitTitleChangesBeforeReturning() {
        for (kind in
            listOf("watched", "unwatched", "favorite", "unfavorite", "follow", "unfollow")) {
            assertTrue(shouldSynchronizeAccountMutationImmediately(kind, true, true, false))
            assertFalse(shouldSynchronizeAccountMutationImmediately(kind, false, true, false))
        }
    }

    @Test
    fun confirmsExplicitChangesAndPreservesFallbackAndFailureBehavior() {
        assertTrue(confirmAccountMutation("favorite", true, "favorite", "applied"))
        assertTrue(confirmAccountMutation("follow", false, "follow", "duplicate"))
        assertFalse(confirmAccountMutation("watched", true, "watched", "rejected"))
        assertFalse(confirmAccountMutation("unfavorite", false, "favorite", "duplicate"))
        assertTrue(confirmAccountMutation("complete", true, "complete", null))
        assertTrue(
            runCatching { confirmAccountMutation("unfollow", true, "unfollow", "superseded") }
                .exceptionOrNull() is IOException
        )
    }
}
