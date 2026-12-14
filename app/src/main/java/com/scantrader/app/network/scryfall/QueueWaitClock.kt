package com.scantrader.app.network.scryfall

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Measures how long a catalog lookup has really been working, leaving out the time it
 * waited in line behind another Scryfall call (mutex, request spacing, 429 back-off).
 * [ScryfallClient] pauses it while it queues and resumes it when the HTTP call starts.
 */
class QueueWaitClock(
    private val now: () -> Long = { System.currentTimeMillis() },
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<QueueWaitClock>

    private val startedAt = now()
    private var pausedAt: Long? = null
    private var pausedTotal = 0L

    /** Idempotent: a second call while paused changes nothing. */
    @Synchronized
    fun pause() {
        if (pausedAt == null) pausedAt = now()
    }

    /** Idempotent: a call while running changes nothing. */
    @Synchronized
    fun resume() {
        val since = pausedAt ?: return
        pausedTotal += now() - since
        pausedAt = null
    }

    /** Milliseconds of work so far, without queue time. */
    @Synchronized
    fun activeMs(): Long = now() - startedAt - queuedMs()

    /** Milliseconds spent waiting in line so far. */
    @Synchronized
    fun queuedMs(): Long = pausedTotal + (pausedAt?.let { now() - it } ?: 0L)
}