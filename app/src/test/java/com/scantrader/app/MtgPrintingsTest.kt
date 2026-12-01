package com.scantrader.app

import com.scantrader.app.data.catalog.MtgPrintings
import com.scantrader.app.data.catalog.toIdentifiedCard
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallGate
import com.scantrader.app.network.scryfall.ScryfallPrices
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class MtgPrintingsTest {
    @Test
    fun parseUserQuerySplitsTrailingCollector() {
        assertEquals(MtgPrintings.UserQuery("Lightning Bolt", "161"), MtgPrintings.parseUserQuery("Lightning Bolt 161"))
        assertEquals(MtgPrintings.UserQuery("Lightning Bolt", "161a"), MtgPrintings.parseUserQuery("  Lightning Bolt 161a "))
        assertEquals(MtgPrintings.UserQuery("Lightning Bolt", null), MtgPrintings.parseUserQuery("Lightning Bolt"))
        assertEquals(null, MtgPrintings.parseUserQuery("   "))
    }

    @Test
    fun exactQueryIsPaperAndQuotedName() {
        assertEquals("!\"Lightning Bolt\" game:paper", MtgPrintings.exactQuery("Lightning Bolt"))
        assertEquals("!\"Bolt\" game:paper", MtgPrintings.exactQuery("Bolt\""))
    }

    @Test
    fun arrangePutsCurrentFirstThenYearAscending() {
        val lea = print("lea", "1993-08-05", "lea-id")
        val m10 = print("m10", "2009-07-17", "m10-id")
        val clu = print("clu", "2024-02-09", "clu-id")
        val unknown = print("xyz", releasedAt = null, id = "xyz-id")
        val arranged = MtgPrintings.arrange(listOf(clu, unknown, lea, m10).map { it.toIdentifiedCard() }, current = m10.toIdentifiedCard())
        assertEquals(listOf("m10", "lea", "clu", "xyz"), arranged.map { it.setCode })
    }

    @Test
    fun loadFollowsHasMoreAndStops() = runBlocking {
        val api = PagingApi(
            pages = mapOf(
                1 to listOf(print("lea", "1993-08-05", "1"), print("2ed", "1993-12-01", "2")),
                2 to listOf(print("m10", "2009-07-17", "3")),
                3 to listOf(print("should-not-load", "2010-01-01", "4")),
            ),
            hasMoreUntil = 2,
        )
        val list = MtgPrintings.load(client(api), "Lightning Bolt", current = print("2ed", "1993-12-01", "2").toIdentifiedCard())
        assertEquals(listOf(1, 2), api.pagesRequested)
        assertEquals(listOf("2ed", "lea", "m10"), list.map { it.setCode })
        assertTrue(api.lastQuery!!.contains("!\"Lightning Bolt\""))
        assertTrue(api.lastQuery!!.contains("game:paper"))
        assertFalse(api.lastQuery!!.contains("is:digital"))
    }

    @Test
    fun loadStopsAtMaxPagesEvenWhenHasMore() = runBlocking {
        val pages = (1..MtgPrintings.MAX_PAGES + 2).associateWith { page ->
            listOf(print("s$page", "199${page % 10}-01-01", "id-$page"))
        }
        val api = PagingApi(pages, hasMoreUntil = MtgPrintings.MAX_PAGES + 2)
        val list = MtgPrintings.load(client(api), "Lightning Bolt")
        assertEquals((1..MtgPrintings.MAX_PAGES).toList(), api.pagesRequested)
        assertEquals(MtgPrintings.MAX_PAGES, list.size)
    }

    @Test
    fun nameAndNumberKeepsOnlyThatCollectorThenFallsBack() = runBlocking {
        val api = PagingApi(
            pages = mapOf(
                1 to listOf(
                    print("lea", "1993-08-05", "lea", number = "161"),
                    print("m10", "2009-07-17", "m10", number = "146"),
                    print("2ed", "1993-12-01", "2ed", number = "161"),
                ),
            ),
            hasMoreUntil = 0,
        )
        val filtered = MtgPrintings.searchUserQuery(client(api), "Lightning Bolt 161")
        assertEquals(listOf("lea", "2ed"), filtered.map { it.setCode })
        assertTrue(filtered.all { it.collectorNumber == "161" })

        api.pagesRequested.clear()
        val fallback = MtgPrintings.searchUserQuery(client(api), "Lightning Bolt 999")
        assertEquals(listOf("lea", "2ed", "m10"), fallback.map { it.setCode })
    }

    @Test
    fun inexactNameUsesFuzzyThenAllPrints() = runBlocking {
        val official = print("lea", "1993-08-05", "lea")
        val reprint = print("m10", "2009-07-17", "m10")
        val api = PagingApi(
            pages = mapOf(1 to listOf(official, reprint)),
            hasMoreUntil = 0,
            fuzzy = official.copy(name = "Lightning Bolt"),
        )
        // Exact search for the typo returns nothing; fuzzy resolves the name.
        api.emptyExactFor = setOf("Lightnng Bolt")
        val list = MtgPrintings.searchUserQuery(client(api), "Lightnng Bolt")
        assertEquals("Lightnng Bolt", api.fuzzyRequested)
        assertEquals(listOf("lea", "m10"), list.map { it.setCode })
        assertTrue(api.queries.any { it.contains("!\"Lightning Bolt\"") })
    }

    private fun client(api: ScryfallApi) =
        ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L }))

    private fun print(
        set: String,
        releasedAt: String?,
        id: String,
        number: String = "161",
    ) = ScryfallCard(
        id = id,
        name = "Lightning Bolt",
        set = set,
        setName = set.uppercase(),
        collectorNumber = number,
        releasedAt = releasedAt,
        prices = ScryfallPrices(eur = "1.00"),
    )

    private class PagingApi(
        val pages: Map<Int, List<ScryfallCard>>,
        val hasMoreUntil: Int,
        var fuzzy: ScryfallCard? = null,
        var emptyExactFor: Set<String> = emptySet(),
    ) : ScryfallApi {
        val pagesRequested = mutableListOf<Int>()
        val queries = mutableListOf<String>()
        var lastQuery: String? = null
        var fuzzyRequested: String? = null

        override suspend fun cardBySetAndNumber(set: String, number: String) = error("unused")
        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String) = error("unused")
        override suspend fun cardById(id: String) = error("unused")

        override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
            lastQuery = query
            queries += query
            val name = Regex("!\"([^\"]+)\"").find(query)?.groupValues?.get(1)
            if (name != null && name in emptyExactFor) {
                return ScryfallSearchResponse(emptyList(), hasMore = false)
            }
            pagesRequested += page
            val data = pages[page].orEmpty()
            val hasMore = page < hasMoreUntil
            return ScryfallSearchResponse(
                data = data,
                hasMore = hasMore,
                nextPage = if (hasMore) "https://api.scryfall.com/cards/search?page=${page + 1}" else null,
            )
        }

        override suspend fun namedFuzzy(fuzzy: String): ScryfallCard {
            fuzzyRequested = fuzzy
            return this.fuzzy ?: throw notFound()
        }

        override suspend fun namedFuzzyInSet(fuzzy: String, set: String) = error("unused")

        private fun notFound(): HttpException {
            val body = "no".toResponseBody("text/plain".toMediaType())
            return HttpException(Response.error<String>(404, body))
        }
    }
}

class ConfirmSelectionTest {
    @Test
    fun canSaveAcceptsAPrintOnlyInTheExpandedList() {
        val scan = card("lea", "abc")
        val other = card("m10", "def")
        assertFalse(com.scantrader.app.ui.confirm.ConfirmSelection.canSave(other, listOf(scan), emptyList()))
        assertTrue(com.scantrader.app.ui.confirm.ConfirmSelection.canSave(other, listOf(scan), listOf(scan, other)))
        assertTrue(com.scantrader.app.ui.confirm.ConfirmSelection.canSave(scan, listOf(scan), emptyList()))
    }

    @Test
    fun pickedPrintIsNotResetWhenMissingFromScanCandidates() {
        val scan = card("lea", "abc")
        val picked = card("m10", "def")
        val follow = com.scantrader.app.ui.confirm.ConfirmSelection.shouldFollowLiveList(
            selected = picked,
            preferred = scan,
            candidates = listOf(scan),
            printings = listOf(scan, picked),
            userPicked = true,
            lockedMismatch = false,
        )
        assertFalse(follow)
        val wouldResetWithoutFix = com.scantrader.app.ui.confirm.ConfirmSelection.shouldFollowLiveList(
            selected = picked,
            preferred = scan,
            candidates = listOf(scan),
            printings = emptyList(),
            userPicked = false,
            lockedMismatch = false,
        )
        assertTrue(wouldResetWithoutFix)
    }

    private fun card(set: String, id: String) = IdentifiedCard(
        game = Game.MTG,
        name = "Lightning Bolt",
        setCode = set,
        setName = set.uppercase(),
        collectorNumber = "161",
        scryfallId = id,
    )
}
