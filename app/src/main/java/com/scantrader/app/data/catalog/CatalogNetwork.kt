package com.scantrader.app.data.catalog

import com.scantrader.app.network.scryfall.QueueWaitClock
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** Catalog network calls give up and the caller keeps the local hit. */
object CatalogNetwork {
    const val TIMEOUT_MS = 4_000L

    /** Exact `/cards/{set}/{cn}` after the broad lookup already timed out. */
    const val EXACT_TIMEOUT_MS = 7_000L

    /**
     * Longest a lookup may stand in the Scryfall queue before it gives up anyway.
     * The queue is one call at a time, so this only guards against a stuck call ahead of it.
     */
    const val MAX_QUEUE_MS = 15_000L

    private const val MIN_SLICE_MS = 25L

    /**
     * Runs [fetch] and returns null once it has worked [timeoutMs]. The clock starts when the
     * HTTP request starts: time spent waiting for another Scryfall call (see [QueueWaitClock])
     * does not count, up to [maxQueueMs]. Errors from [fetch] are rethrown.
     */
    suspend fun <T> awaitOrNull(
        timeoutMs: Long = TIMEOUT_MS,
        maxQueueMs: Long = MAX_QUEUE_MS,
        fetch: suspend () -> T,
    ): T? = coroutineScope {
        val clock = QueueWaitClock()
        val work = async(clock) { fetch() }
        while (work.isActive) {
            val left = timeoutMs - clock.activeMs()
            if (left <= 0L || clock.queuedMs() > maxQueueMs) {
                work.cancelAndJoin()
                return@coroutineScope null
            }
            withTimeoutOrNull(left.coerceAtLeast(MIN_SLICE_MS)) { work.join() }
        }
        work.await()
    }
}