package com.scantrader.app.network.scryfall

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext
import retrofit2.HttpException

/** One in-flight Scryfall call at a time, spaced by [ScryfallGate]. */
class ScryfallClient(
    private val api: ScryfallApi,
    val gate: ScryfallGate = ScryfallGate(),
) {
    private val mutex = Mutex()

    fun coolingDown(): Boolean = gate.coolingDown()

    fun cooldownRemainingMs(): Long = gate.cooldownRemainingMs()

    suspend fun cardBySetAndNumber(
        set: String,
        number: String,
        armScanCooldown: Boolean = true,
    ): ScryfallCard {
        val key = "set:${gate.normalize(set)}:${gate.normalize(number)}"
        return read(key, armScanCooldown) { api.cardBySetAndNumber(set, number) }
    }

    suspend fun cardById(id: String): ScryfallCard {
        val key = "id:${gate.normalize(id)}"
        return read(key) { api.cardById(id) }
    }

    /**
     * Localized print for [set]/[number], or null when that language has no card.
     * Cached, including the 404, so autoscan does not repeat it every frame.
     */
    suspend fun cardBySetNumberLang(
        set: String,
        number: String,
        lang: String,
        armScanCooldown: Boolean = true,
    ): ScryfallCard? {
        val key = "setlang:${gate.normalize(set)}:${gate.normalize(number)}:${gate.normalize(lang)}"
        return when (val hit = gate.cached(key)) {
            is ScryfallGate.Cached.Value -> hit.payload as ScryfallCard
            ScryfallGate.Cached.Empty -> null
            null -> try {
                val card = guarded(armScanCooldown) { api.cardBySetNumberLang(set, number, lang) }
                gate.store(key, ScryfallGate.Cached.Value(card))
                card
            } catch (e: HttpException) {
                if (e.code() == 404) {
                    gate.store(key, ScryfallGate.Cached.Empty)
                    null
                } else {
                    throw e
                }
            }
        }
    }

    suspend fun search(query: String, unique: String = "prints", page: Int = 1): ScryfallSearchResponse {
        val key = "q:${gate.normalize(query)}:$unique:$page"
        return read(key) { api.search(query, unique, page) }
    }

    /**
     * Follows `has_more` / page numbers up to [maxPages]. Spacing and 429
     * handling stay in [guarded].
     */
    suspend fun searchAllPages(
        query: String,
        unique: String = "prints",
        maxPages: Int = 8,
    ): List<ScryfallCard> {
        val out = ArrayList<ScryfallCard>()
        var page = 1
        val cap = maxPages.coerceAtLeast(1)
        while (page <= cap) {
            val response = search(query, unique, page)
            out += response.data
            if (!response.hasMore || response.data.isEmpty()) break
            page++
        }
        return out
    }

    /**
     * Single closest card. Null when Scryfall has no fuzzy match (cached).
     * [set] limits the match (`fuzzy=Goblir&set=hob`).
     */
    suspend fun namedFuzzy(name: String, set: String? = null): ScryfallCard? {
        val setKey = set?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val key = if (setKey == null) {
            "fuzzy:${gate.normalize(name)}"
        } else {
            "fuzzy:${gate.normalize(name)}:set:$setKey"
        }
        return when (val hit = gate.cached(key)) {
            is ScryfallGate.Cached.Value -> hit.payload as ScryfallCard
            ScryfallGate.Cached.Empty -> null
            null -> try {
                val card = guarded {
                    if (setKey == null) api.namedFuzzy(name) else api.namedFuzzyInSet(name, setKey)
                }
                gate.store(key, ScryfallGate.Cached.Value(card))
                card
            } catch (e: HttpException) {
                if (e.code() == 404) {
                    gate.store(key, ScryfallGate.Cached.Empty)
                    null
                } else {
                    throw e
                }
            }
        }
    }

    private suspend fun <T : Any> read(
        key: String,
        armScanCooldown: Boolean = true,
        block: suspend () -> T,
    ): T {
        when (val hit = gate.cached(key)) {
            is ScryfallGate.Cached.Value -> @Suppress("UNCHECKED_CAST") return hit.payload as T
            ScryfallGate.Cached.Empty -> throw ScryfallMissException()
            null -> Unit
        }
        return try {
            val value = guarded(armScanCooldown, block)
            gate.store(key, ScryfallGate.Cached.Value(value))
            value
        } catch (e: HttpException) {
            if (e.code() == 404) {
                gate.store(key, ScryfallGate.Cached.Empty)
            }
            throw e
        }
    }

    private suspend fun <T> guarded(
        armScanCooldown: Boolean = true,
        block: suspend () -> T,
    ): T {
        if (gate.coolingDown()) throw ScryfallBusyException()
        // The lookup's timeout counts from the HTTP request, not from standing in this queue.
        val clock = coroutineContext[QueueWaitClock]
        clock?.pause()
        try {
            return mutex.withLock { guardedLocked(armScanCooldown, clock, block) }
        } finally {
            clock?.resume()
        }
    }

    private suspend fun <T> guardedLocked(
        armScanCooldown: Boolean,
        clock: QueueWaitClock?,
        block: suspend () -> T,
    ): T {
        if (gate.coolingDown()) throw ScryfallBusyException()
        var attempt = 0
        while (true) {
            val wait = gate.millisUntilAllowed()
            if (wait > 0) delay(wait)
            gate.markStarted()
            clock?.resume()
            try {
                return block()
            } catch (e: HttpException) {
                // Back-off after a 429 is waiting, not working.
                clock?.pause()
                if (e.code() == 429 && !armScanCooldown) {
                    throw ScryfallBusyException()
                }
                if (e.code() != 429 || attempt >= 2) {
                    if (e.code() == 429) {
                        gate.onRateLimited(e.response()?.headers()?.get("Retry-After"), attempt)
                        throw ScryfallBusyException()
                    }
                    throw e
                }
                val backoff = gate.onRateLimited(
                    e.response()?.headers()?.get("Retry-After"),
                    attempt,
                )
                attempt++
                delay(backoff)
            }
        }
    }
}

class ScryfallBusyException : RuntimeException("Scryfall occupato, riprovo…")

class ScryfallMissException : RuntimeException()
