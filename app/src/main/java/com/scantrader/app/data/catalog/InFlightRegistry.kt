package com.scantrader.app.data.catalog

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One lookup per card identity at a time. A caller that asks for an identity already being
 * looked up waits for that lookup and shares its result instead of sending the same Scryfall
 * calls again. When the running lookup is cancelled the waiting caller takes over.
 * Once the lookup has finished, the next request starts a new one.
 */
class InFlightRegistry<T> {
    private val running = ConcurrentHashMap<String, CompletableDeferred<T>>()

    class Result<T>(
        val value: T,
        /** True when this caller waited for a lookup that was already running. */
        val joined: Boolean,
        /** Lookups of other identities running when this caller asked. */
        val othersAtStart: Int,
    )

    fun size(): Int = running.size

    suspend fun run(key: String, block: suspend (othersAtStart: Int) -> T): Result<T> {
        while (true) {
            val mine = CompletableDeferred<T>()
            val others = running.size
            val existing = running.putIfAbsent(key, mine)
            if (existing == null) {
                try {
                    val value = block(others)
                    running.remove(key, mine)
                    mine.complete(value)
                    return Result(value, joined = false, othersAtStart = others)
                } catch (c: CancellationException) {
                    running.remove(key, mine)
                    mine.cancel(c)
                    throw c
                } catch (t: Throwable) {
                    running.remove(key, mine)
                    mine.completeExceptionally(t)
                    throw t
                }
            }
            try {
                return Result(existing.await(), joined = true, othersAtStart = others)
            } catch (c: CancellationException) {
                // Either this caller was cancelled (rethrown here) or the running lookup was: take over.
                currentCoroutineContext().ensureActive()
            }
        }
    }
}

/** Same card, same key: OCR look-alikes (I/l/1, O/0, apostrophe shapes) and punctuation do not matter. */
object LookupIdentity {
    fun key(game: String, name: String?, collector: String?, set: String?): String {
        val cn = collector.orEmpty().trim().lowercase().trimStart('0')
        return "${game.lowercase()}|${foldName(name)}|$cn|${set.orEmpty().trim().lowercase()}"
    }

    private fun foldName(raw: String?): String = buildString {
        for (ch in raw.orEmpty().lowercase()) {
            val folded = when (ch) {
                'l', '1', '|', '!' -> 'i'
                '0' -> 'o'
                else -> ch
            }
            if (folded.isLetterOrDigit()) append(folded)
        }
    }
}