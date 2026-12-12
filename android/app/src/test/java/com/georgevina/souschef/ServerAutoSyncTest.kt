package com.georgevina.souschef

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerAutoSyncTest {
    private val home = "server-" + "a".repeat(64) + ".db"
    private val second = "server-" + "b".repeat(64) + ".db"

    @Test fun editsRestartDelayAndPauseCancelsPendingSync() = runTest {
        val calls = mutableListOf<Long>()
        val sync = ServerAutoSync(this) { calls.add(currentTime); ServerAutoSync.Result.Done }
        sync.resume(home)
        advanceTimeBy(1_400)
        sync.edited(home)
        advanceTimeBy(1_499)
        assertTrue(calls.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf(2_900L), calls)
        sync.edited(home)
        sync.pause(home)
        advanceUntilIdle()
        assertEquals(1, calls.size)
        sync.resume(home)
        sync.now(home)
        runCurrent()
        assertEquals(listOf(2_900L, 2_901L), calls)
    }

    @Test fun suspendsDuringNetworkAndRunsOnlyOneAdditionalPassForNewEdits() = runTest {
        val hold = CompletableDeferred<Unit>()
        var count = 0
        val sync = ServerAutoSync(this) {
            count++
            hold.await()
            ServerAutoSync.Result.Done
        }
        sync.resume(home)
        sync.now(home)
        runCurrent()
        repeat(5) { sync.edited(home) }
        advanceTimeBy(5_000)
        assertEquals(1, count)
        hold.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, count)
    }

    @Test fun switchingIgnoresStaleTimersAndOldCompletion() = runTest {
        val hold = CompletableDeferred<Unit>()
        val keys = mutableListOf<String>()
        val sync = ServerAutoSync(this) {
            keys.add(it)
            hold.await()
            ServerAutoSync.Result.Done
        }
        assertThrows(IllegalArgumentException::class.java) { sync.resume("local") }
        sync.resume(home)
        advanceTimeBy(1_501)
        sync.pause(home)
        sync.resume(second)
        sync.pause(home)
        sync.now(home)
        hold.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(home, second), keys)
        assertFalse(sync.active(home))
    }

    @Test fun offlineBackoffIsBoundedAndPausingStopsRetries() = runTest {
        val times = mutableListOf<Long>()
        val sync = ServerAutoSync(this) {
            times.add(currentTime)
            ServerAutoSync.Result.Retry
        }
        sync.resume(home)
        advanceTimeBy(140_000)
        sync.pause(home)
        advanceUntilIdle()
        assertEquals(listOf(1_500L, 6_500L, 16_500L, 36_500L, 76_500L, 136_500L), times)
    }
}
