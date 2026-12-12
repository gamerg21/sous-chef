package com.georgevina.souschef

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Main-thread scheduler. A save during an exchange requests one more pass.
// Pausing cancels a scheduled start, never a commit that may be in flight.
internal class ServerAutoSync(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = 1_500,
    private val retryMillis: Long = 5_000,
    private val exchange: suspend (String) -> Result
) {
    enum class Result { Done, Retry, Deferred }
    private var target: String? = null
    private var timer: Job? = null
    private var running = false
    private var again = false
    private var backoff = retryMillis

    fun resume(key: String) {
        ServerKey(key)
        target = key
        backoff = retryMillis
        request(key, debounceMillis)
    }

    fun pause(key: String) {
        if (target != key) return
        target = null
        again = false
        timer?.cancel()
        timer = null
    }

    fun active(key: String) = target == key
    fun edited(key: String) = request(key, debounceMillis)
    fun now(key: String) = request(key, 0)

    private fun request(key: String, wait: Long) {
        if (!active(key)) return
        timer?.cancel()
        if (running) {
            again = true
            return
        }
        val scheduled = scope.launch(start = CoroutineStart.LAZY) {
            delay(wait)
            if (!active(key)) return@launch
            timer = null
            running = true
            val result = try { exchange(key) } finally { running = false }
            val next = target ?: return@launch
            when {
                again || key != next -> {
                    again = false
                    request(next, debounceMillis)
                }
                result == Result.Deferred -> request(next, debounceMillis)
                result == Result.Retry -> {
                    val interval = backoff
                    backoff = (backoff * 2).coerceAtMost(60_000L)
                    request(next, interval)
                }
                else -> backoff = retryMillis
            }
        }
        timer = scheduled
        scheduled.start()
    }
}

internal class ServerDeferred : Exception()

internal fun KitchenState.canSyncServer(key: String) =
    selected == key && serverName != null && !busy && !error && session?.keep != true && sharedRecipe == null
