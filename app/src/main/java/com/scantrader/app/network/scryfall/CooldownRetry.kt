package com.scantrader.app.network.scryfall

import kotlinx.coroutines.delay

/** Waits out a Scryfall 429 cooldown and runs the call again. */
object CooldownRetry {
    const val MAX_RETRIES = 2
    const val MIN_WAIT_MS = 250L
    const val MAX_WAIT_MS = 30_000L

    /**
     * Runs [block]; on [ScryfallBusyException] waits for [remainingMs] (clamped) and tries again,
     * at most [maxRetries] times. The last busy error is rethrown. Other errors pass through.
     */
    suspend fun <T> run(
        maxRetries: Int = MAX_RETRIES,
        remainingMs: () -> Long,
        wait: suspend (Long) -> Unit = { delay(it) },
        block: suspend () -> T,
    ): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (busy: ScryfallBusyException) {
                if (attempt >= maxRetries) throw busy
                attempt++
                wait(remainingMs().coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
            }
        }
    }
}