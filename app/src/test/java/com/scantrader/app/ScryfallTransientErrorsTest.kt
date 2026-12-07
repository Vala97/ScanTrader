package com.scantrader.app

import com.scantrader.app.data.catalog.CatalogFailureReason
import com.scantrader.app.data.catalog.CatalogFailures
import com.scantrader.app.data.catalog.CatalogLookup
import com.scantrader.app.data.catalog.MtgPrintings
import com.scantrader.app.data.catalog.ScryfallUnavailableException
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.network.scryfall.CooldownRetry
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallBusyException
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallGate
import com.scantrader.app.network.scryfall.ScryfallMissException
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import com.scantrader.app.network.tcgdex.TcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexCard
import com.scantrader.app.network.tcgdex.TcgdexCardBrief
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class CooldownRetryTest {
    @Test
    fun retriesAfterTheCooldownAndReturnsTheResult() = runBlocking {
        var calls = 0
        val waits = mutableListOf<Long>()
        val result = CooldownRetry.run(
            remainingMs = { 1_500L },
            wait = { waits += it },
        ) {
            calls++
            if (calls == 1) throw ScryfallBusyException()
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(2, calls)
        assertEquals(listOf(1_500L), waits)
    }

    @Test
    fun givesUpAfterTheRetriesAndRethrowsBusy() = runBlocking {
        var calls = 0
        try {
            CooldownRetry.run(remainingMs = { 0L }, wait = {}) {
                calls++
                throw ScryfallBusyException()
            }
            fail("expected busy")
        } catch (_: ScryfallBusyException) {
        }
        assertEquals(1 + CooldownRetry.MAX_RETRIES, calls)
    }

    @Test
    fun otherErrorsAreNotRetried() = runBlocking {
        var calls = 0
        try {
            CooldownRetry.run(remainingMs = { 0L }, wait = {}) {
                calls++
                throw IOException("down")
            }
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertEquals(1, calls)
    }

    @Test
    fun waitIsClamped() = runBlocking {
        val waits = mutableListOf<Long>()
        var calls = 0
        CooldownRetry.run(remainingMs = { if (calls == 1) 0L else 120_000L }, wait = { waits += it }) {
            calls++
            if (calls <= 2) throw ScryfallBusyException()
        }
        assertEquals(listOf(CooldownRetry.MIN_WAIT_MS, CooldownRetry.MAX_WAIT_MS), waits)
    }

    @Test
    fun gateReportsTheRemainingCooldown() {
        var now = 1_000L
        val gate = ScryfallGate(minSpacingMs = 0L, now = { now })
        assertEquals(0L, gate.cooldownRemainingMs())
        gate.onRateLimited("2", 0)
        assertEquals(2_000L, gate.cooldownRemainingMs())
        now = 2_500L
        assertEquals(500L, gate.cooldownRemainingMs())
        now = 4_000L
        assertEquals(0L, gate.cooldownRemainingMs())
        assertFalse(gate.coolingDown())
    }
}

class CatalogFailuresTest {
    @Test
    fun classifiesFailures() {
        assertEquals(CatalogFailureReason.BUSY, CatalogFailures.classify(ScryfallBusyException()))
        assertEquals(CatalogFailureReason.NOT_FOUND, CatalogFailures.classify(ScryfallMissException()))
        assertEquals(CatalogFailureReason.NOT_FOUND, CatalogFailures.classify(http(404)))
        assertEquals(CatalogFailureReason.HTTP, CatalogFailures.classify(http(500)))
        assertEquals(CatalogFailureReason.TIMEOUT, CatalogFailures.classify(SocketTimeoutException()))
        assertEquals(CatalogFailureReason.NETWORK, CatalogFailures.classify(IOException("dns")))
        assertEquals(
            CatalogFailureReason.TIMEOUT,
            CatalogFailures.classify(ScryfallUnavailableException(CatalogFailureReason.TIMEOUT)),
        )
    }

    @Test
    fun onlyRealFailuresAreTransient() {
        assertTrue(CatalogFailureReason.TIMEOUT.transient)
        assertTrue(CatalogFailureReason.BUSY.transient)
        assertTrue(CatalogFailureReason.NETWORK.transient)
        assertTrue(CatalogFailureReason.HTTP.transient)
        assertFalse(CatalogFailureReason.NOT_FOUND.transient)
        assertFalse(CatalogFailureReason.EMPTY.transient)
    }

    @Test
    fun missesAreNotWrapped() {
        val miss = http(404)
        assertTrue(CatalogFailures.isMiss(miss))
        assertTrue(CatalogFailures.asUnavailable(IOException("x")) is ScryfallUnavailableException)
        assertTrue(CatalogFailures.asUnavailable(ScryfallBusyException()) is ScryfallBusyException)
    }

    @Test
    fun logLineNamesTheReason() {
        val line = CatalogFailures.logLine("MTG", CatalogFailureReason.TIMEOUT, "name=\"X\"", elapsedMs = 4012, inflight = "none")
        assertEquals("catalog: no result game=MTG reason=timeout ms=4012 inflight=none name=\"X\"", line)
    }

    private fun http(code: Int) =
        HttpException(Response.error<String>(code, "no".toResponseBody("text/plain".toMediaType())))
}

class MtgSearchFailureTest {
    private val card = ScryfallCard(
        id = "snc-224",
        name = "Spara's Adjudicators",
        set = "snc",
        setName = "Streets of New Capenna",
        collectorNumber = "224",
        releasedAt = "2022-04-29",
    )

    @Test
    fun networkErrorIsNotAnEmptyResult() = runBlocking {
        val api = FakeApi(searchFn = { throw SocketTimeoutException("timeout") })
        try {
            MtgPrintings.searchUserQuery(client(api), "Spara's Adjudicator")
            fail("expected ScryfallUnavailableException")
        } catch (e: ScryfallUnavailableException) {
            assertEquals(CatalogFailureReason.TIMEOUT, e.reason)
            assertEquals(CatalogFailures.UNAVAILABLE_MESSAGE, e.message)
        }
    }

    @Test
    fun serverErrorIsNotAnEmptyResult() = runBlocking {
        val api = FakeApi(searchFn = { throw http(503) })
        try {
            MtgPrintings.searchUserQuery(client(api), "Spara's Adjudicator")
            fail("expected ScryfallUnavailableException")
        } catch (e: ScryfallUnavailableException) {
            assertEquals(CatalogFailureReason.HTTP, e.reason)
        }
    }

    @Test
    fun notFoundStaysAnEmptyResult() = runBlocking {
        val api = FakeApi(searchFn = { throw http(404) }, fuzzyFn = { throw http(404) })
        assertTrue(MtgPrintings.searchUserQuery(client(api), "Nothing Here").isEmpty())
    }

    @Test
    fun fuzzyNetworkErrorIsReported() = runBlocking {
        val api = FakeApi(searchFn = { throw http(404) }, fuzzyFn = { throw IOException("reset") })
        try {
            MtgPrintings.searchUserQuery(client(api), "Spara's Adjudicator")
            fail("expected ScryfallUnavailableException")
        } catch (e: ScryfallUnavailableException) {
            assertEquals(CatalogFailureReason.NETWORK, e.reason)
        }
    }

    @Test
    fun fuzzyCardIsKeptWhenThePrintListFails() = runBlocking {
        var searches = 0
        val api = FakeApi(
            searchFn = {
                searches++
                if (searches == 1) throw http(404) else throw IOException("reset")
            },
            fuzzyFn = { card },
        )
        val list = MtgPrintings.searchUserQuery(client(api), "Spara's Adjudicator")
        assertEquals(listOf("snc"), list.map { it.setCode })
    }

    @Test
    fun busyReachesTheCaller() = runBlocking {
        val gate = ScryfallGate(minSpacingMs = 0L, now = { 0L })
        gate.onRateLimited("30", 0)
        val client = ScryfallClient(FakeApi(), gate)
        try {
            MtgPrintings.searchUserQuery(client, "Spara's Adjudicator")
            fail("expected busy")
        } catch (_: ScryfallBusyException) {
        }
    }

    private fun client(api: ScryfallApi) =
        ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L }))
}

class CatalogLookupFailureTest {
    private val card = ScryfallCard(
        id = "snc-224",
        name = "Spara's Adjudicators",
        set = "snc",
        setName = "Streets of New Capenna",
        collectorNumber = "224",
    )
    private val parsed = ParsedCardText(nameGuess = "Spara's Adjudicator", collectorNumber = "224", setCode = null)

    @Test
    fun slowFirstPassIsRetriedWhenNoSetWasRead() = runBlocking {
        var calls = 0
        val api = FakeApi(
            searchFn = { query ->
                if (calls++ == 0) delay(2_000)
                if (query.contains("cn:224")) ScryfallSearchResponse(listOf(card)) else throw http(404)
            },
        )
        val lookup = lookup(api, networkTimeoutMs = 100, exactTimeoutMs = 5_000)
        val result = lookup.identify(Game.MTG, parsed)
        assertEquals(listOf("snc-224"), result.map { it.scryfallId })
        assertNull(lookup.lastFailure)
    }

    @Test
    fun twoTimeoutsReportTimeout() = runBlocking {
        val api = FakeApi(searchFn = { delay(5_000); ScryfallSearchResponse(emptyList()) })
        val lookup = lookup(api, networkTimeoutMs = 50, exactTimeoutMs = 100)
        assertTrue(lookup.identify(Game.MTG, parsed).isEmpty())
        assertEquals(CatalogFailureReason.TIMEOUT, lookup.lastFailure)
    }

    @Test
    fun genuineMissIsEmptyNotTimeout() = runBlocking {
        val api = FakeApi(searchFn = { throw http(404) }, fuzzyFn = { throw http(404) })
        val lookup = lookup(api, networkTimeoutMs = 2_000, exactTimeoutMs = 2_000)
        assertTrue(lookup.identify(Game.MTG, parsed).isEmpty())
        assertEquals(CatalogFailureReason.EMPTY, lookup.lastFailure)
    }

    @Test
    fun networkErrorIsRecordedAndRethrown() = runBlocking {
        val api = FakeApi(searchFn = { throw IOException("offline") })
        val lookup = lookup(api, networkTimeoutMs = 2_000, exactTimeoutMs = 2_000)
        try {
            lookup.identify(Game.MTG, parsed)
            fail("expected IOException")
        } catch (_: IOException) {
        }
        assertEquals(CatalogFailureReason.NETWORK, lookup.lastFailure)
    }

    @Test
    fun lastFailureIsResetByTheNextLookup() = runBlocking {
        // Scryfall misses are cached per query, so the second lookup asks something else.
        val api = FakeApi(
            searchFn = { query -> if (query.contains("cn:225")) ScryfallSearchResponse(listOf(card)) else throw http(404) },
            fuzzyFn = { throw http(404) },
        )
        val lookup = lookup(api, networkTimeoutMs = 2_000, exactTimeoutMs = 2_000)
        assertTrue(lookup.identify(Game.MTG, parsed).isEmpty())
        assertEquals(CatalogFailureReason.EMPTY, lookup.lastFailure)
        assertEquals(1, lookup.identify(Game.MTG, parsed.copy(collectorNumber = "225")).size)
        assertNull(lookup.lastFailure)
    }

    private fun lookup(api: ScryfallApi, networkTimeoutMs: Long, exactTimeoutMs: Long) = CatalogLookup(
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

private fun http(code: Int) =
    HttpException(Response.error<String>(code, "no".toResponseBody("text/plain".toMediaType())))

private class FakeApi(
    private val searchFn: suspend (String) -> ScryfallSearchResponse = { ScryfallSearchResponse(emptyList()) },
    private val fuzzyFn: suspend () -> ScryfallCard = { throw http(404) },
) : ScryfallApi {
    override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard = throw http(404)
    override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard = throw http(404)
    override suspend fun cardById(id: String): ScryfallCard = throw http(404)
    override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse = searchFn(query)
    override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = fuzzyFn()
    override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw http(404)
}