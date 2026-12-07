package com.scantrader.app

import com.scantrader.app.data.catalog.CatalogFailureReason
import com.scantrader.app.data.catalog.CatalogLookup
import com.scantrader.app.data.catalog.CatalogNetwork
import com.scantrader.app.data.catalog.InFlightRegistry
import com.scantrader.app.data.catalog.LookupIdentity
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.network.scryfall.QueueWaitClock
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallGate
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import com.scantrader.app.network.tcgdex.TcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexCard
import com.scantrader.app.network.tcgdex.TcgdexCardBrief
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class QueueWaitClockTest {
    @Test
    fun queueTimeIsNotWorkTime() {
        var t = 1_000L
        val clock = QueueWaitClock { t }
        t += 100
        assertEquals(100L, clock.activeMs())
        clock.pause()
        t += 500
        assertEquals(100L, clock.activeMs())
        assertEquals(500L, clock.queuedMs())
        clock.resume()
        t += 50
        assertEquals(150L, clock.activeMs())
        assertEquals(500L, clock.queuedMs())
    }

    @Test
    fun pauseAndResumeAreIdempotent() {
        var t = 0L
        val clock = QueueWaitClock { t }
        clock.pause()
        t += 10
        clock.pause()
        t += 10
        assertEquals(20L, clock.queuedMs())
        clock.resume()
        clock.resume()
        t += 10
        assertEquals(20L, clock.queuedMs())
        assertEquals(10L, clock.activeMs())
    }
}

class CatalogNetworkClockTest {
    @Test
    fun timeoutCountsWorkNotQueueing() = runBlocking<Unit> {
        val result = CatalogNetwork.awaitOrNull(timeoutMs = 150) {
            val clock = currentCoroutineContext()[QueueWaitClock]!!
            clock.pause()
            delay(400) // standing in line behind another call
            clock.resume()
            delay(20)
            "done"
        }
        assertEquals("done", result)
    }

    @Test
    fun slowRequestStillTimesOut() = runBlocking<Unit> {
        val result = CatalogNetwork.awaitOrNull(timeoutMs = 100) {
            delay(5_000)
            "late"
        }
        assertNull(result)
    }

    @Test
    fun slowRequestAfterQueueingTimesOut() = runBlocking<Unit> {
        val result = CatalogNetwork.awaitOrNull(timeoutMs = 100) {
            val clock = currentCoroutineContext()[QueueWaitClock]!!
            clock.pause()
            delay(200)
            clock.resume()
            delay(5_000)
            "late"
        }
        assertNull(result)
    }

    @Test
    fun queueingForeverStillGivesUp() = runBlocking<Unit> {
        val result = CatalogNetwork.awaitOrNull(timeoutMs = 100, maxQueueMs = 150) {
            currentCoroutineContext()[QueueWaitClock]!!.pause()
            delay(5_000)
            "late"
        }
        assertNull(result)
    }

    @Test
    fun errorsAreRethrown() = runBlocking<Unit> {
        try {
            CatalogNetwork.awaitOrNull(timeoutMs = 1_000) { throw IOException("boom") }
            fail("expected IOException")
        } catch (e: IOException) {
            assertEquals("boom", e.message)
        }
    }

    @Test
    fun secondCallerDoesNotLoseItsBudgetWaitingForTheFirst() = runBlocking<Unit> {
        val api = SlowApi(delaysMs = listOf(300L, 10L))
        val client = ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { System.currentTimeMillis() }))
        val first = launch { client.search("first") }
        delay(30) // the first call now holds the Scryfall queue
        val second = CatalogNetwork.awaitOrNull(timeoutMs = 150) { client.search("second") }
        first.join()
        assertTrue("second call must finish after waiting in line", second != null)
        assertEquals(2, api.calls.get())
    }

    @Test
    fun hungRequestOnTheWireStillTimesOut() = runBlocking<Unit> {
        val api = SlowApi(delaysMs = listOf(5_000L))
        val client = ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { System.currentTimeMillis() }))
        assertNull(CatalogNetwork.awaitOrNull(timeoutMs = 100) { client.search("hung") })
    }
}

class InFlightRegistryTest {
    @Test
    fun sameKeyRunsOnceAndSharesTheResult() = runBlocking<Unit> {
        val registry = InFlightRegistry<String>()
        val runs = AtomicInteger()
        val results = (1..3).map {
            async {
                registry.run("tangled|258") {
                    runs.incrementAndGet()
                    delay(200)
                    "hit"
                }
            }
        }.awaitAll()
        assertEquals(1, runs.get())
        assertEquals(listOf("hit", "hit", "hit"), results.map { it.value })
        assertEquals(1, results.count { !it.joined })
        assertEquals(2, results.count { it.joined })
        assertEquals(0, registry.size())
    }

    @Test
    fun differentKeysRunSideBySide() = runBlocking<Unit> {
        val registry = InFlightRegistry<String>()
        val runs = AtomicInteger()
        val a = async { registry.run("a") { runs.incrementAndGet(); delay(100); "a" } }
        delay(20)
        val b = async { registry.run("b") { others -> runs.incrementAndGet(); delay(10); "b$others" } }
        assertEquals("b1", b.await().value)
        assertEquals("a", a.await().value)
        assertEquals(2, runs.get())
    }

    @Test
    fun afterTheFirstFinishedTheNextRequestRunsAgain() = runBlocking<Unit> {
        val registry = InFlightRegistry<Int>()
        val runs = AtomicInteger()
        val first = registry.run("k") { runs.incrementAndGet() }
        val second = registry.run("k") { runs.incrementAndGet() }
        assertEquals(2, runs.get())
        assertEquals(false, first.joined)
        assertEquals(false, second.joined)
    }

    @Test
    fun waitingCallerTakesOverWhenTheRunningLookupIsCancelled() = runBlocking<Unit> {
        val registry = InFlightRegistry<String>()
        val runs = AtomicInteger()
        val owner = launch {
            registry.run("k") {
                runs.incrementAndGet()
                delay(5_000)
                "owner"
            }
        }
        delay(30)
        val waiter = async {
            registry.run("k") {
                runs.incrementAndGet()
                "waiter"
            }
        }
        delay(30)
        owner.cancel(CancellationException("scene changed"))
        val result = waiter.await()
        assertEquals("waiter", result.value)
        assertEquals(false, result.joined)
        assertEquals(2, runs.get())
    }

    @Test
    fun failureReachesTheWaitingCallerToo() = runBlocking<Unit> {
        val registry = InFlightRegistry<String>()
        val owner = async {
            runCatching { registry.run("k") { delay(100); throw IOException("down") } }
        }
        delay(20)
        val waiter = async { runCatching { registry.run("k") { "unused" } } }
        assertTrue(owner.await().exceptionOrNull() is IOException)
        assertTrue(waiter.await().exceptionOrNull() is IOException)
        assertEquals(0, registry.size())
    }

    @Test
    fun identityIgnoresOcrLookAlikesAndPunctuation() {
        val a = LookupIdentity.key("MTG", "Tangled Islet", "258", null)
        assertEquals(a, LookupIdentity.key("MTG", "Tangled lslet", "0258", null))
        assertEquals(a, LookupIdentity.key("mtg", "  tangled  islet ", "258", null))
        assertTrue(a != LookupIdentity.key("MTG", "Tangled Islet", "259", null))
        assertTrue(a != LookupIdentity.key("MTG", "Tangled Islet", "258", "dmu"))
        assertTrue(a != LookupIdentity.key("POKEMON", "Tangled Islet", "258", null))
    }
}

class CatalogLookupInFlightTest {
    private val card = ScryfallCard(
        id = "dmu-258",
        name = "Tangled Islet",
        set = "dmu",
        setName = "Dominaria United",
        collectorNumber = "258",
    )
    private val parsed = ParsedCardText(nameGuess = "Tangled Islet", collectorNumber = "258", setCode = null)

    @Test
    fun stackedFramesOfTheSameCardSendTheQueryOnce() = runBlocking<Unit> {
        val api = SlowApi(delaysMs = listOf(300L), answer = ScryfallSearchResponse(listOf(card)))
        val lookup = lookup(api)
        val results = (1..3).map {
            async {
                delay(it * 20L)
                lookup.identify(Game.MTG, parsed)
            }
        }.awaitAll()
        assertEquals(1, api.calls.get())
        results.forEach { assertEquals(listOf("dmu-258"), it.map { hit -> hit.scryfallId }) }
    }

    @Test
    fun joinedCallerReportsSameInflight() = runBlocking<Unit> {
        val api = SlowApi(delaysMs = listOf(300L), answer = ScryfallSearchResponse(listOf(card)))
        val lookup = lookup(api)
        val owner = async { lookup.identify(Game.MTG, parsed) }
        delay(50)
        lookup.identify(Game.MTG, parsed.copy(nameGuess = "Tangled lslet"))
        assertEquals("same", lookup.lastInflight)
        owner.await()
    }

    @Test
    fun nextLookupAfterTheFirstFinishedIsNotJoined() = runBlocking<Unit> {
        val api = SlowApi(delaysMs = listOf(10L), answer = ScryfallSearchResponse(listOf(card)))
        val lookup = lookup(api)
        lookup.identify(Game.MTG, parsed)
        assertEquals("none", lookup.lastInflight)
        lookup.identify(Game.MTG, parsed)
        assertEquals("none", lookup.lastInflight)
    }

    @Test
    fun anotherCardRunningIsReportedAsOther() = runBlocking<Unit> {
        val api = SlowApi(delaysMs = listOf(300L, 10L), answer = ScryfallSearchResponse(listOf(card)))
        val lookup = lookup(api)
        val first = async { lookup.identify(Game.MTG, parsed) }
        delay(50)
        lookup.identify(Game.MTG, parsed.copy(nameGuess = "Other Card Name", collectorNumber = "12"))
        assertEquals("other", lookup.lastInflight)
        first.await()
    }

    @Test
    fun timeoutFailureLineCarriesElapsedTimeAndInflight() {
        val line = com.scantrader.app.data.catalog.CatalogFailures.logLine(
            "MTG",
            CatalogFailureReason.TIMEOUT,
            "name=\"Tangled Islet\" cn=258 set=-",
            elapsedMs = 11_042,
            inflight = "same",
        )
        assertEquals(
            "catalog: no result game=MTG reason=timeout ms=11042 inflight=same name=\"Tangled Islet\" cn=258 set=-",
            line,
        )
    }

    private fun lookup(
        api: ScryfallApi,
        networkTimeoutMs: Long = 4_000,
        exactTimeoutMs: Long = 7_000,
    ) = CatalogLookup(
        ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { System.currentTimeMillis() })),
        object : TcgdexApi {
            override suspend fun search(lang: String, name: String?, localId: String?): List<TcgdexCardBrief> =
                emptyList()

            override suspend fun card(lang: String, id: String): TcgdexCard = error("unused")
        },
        networkTimeoutMs = networkTimeoutMs,
        exactTimeoutMs = exactTimeoutMs,
    )
}

/** `search` answers after the next delay in the list (the last one repeats); other calls are 404. */
private class SlowApi(
    private val delaysMs: List<Long>,
    private val answer: ScryfallSearchResponse = ScryfallSearchResponse(emptyList()),
) : ScryfallApi {
    val calls = AtomicInteger()

    private fun notFound() =
        HttpException(Response.error<String>(404, "no".toResponseBody("text/plain".toMediaType())))

    override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard = throw notFound()
    override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard = throw notFound()
    override suspend fun cardById(id: String): ScryfallCard = throw notFound()
    override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = throw notFound()
    override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw notFound()

    override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
        val n = calls.getAndIncrement()
        delay(delaysMs[minOf(n, delaysMs.lastIndex)])
        return answer
    }
}