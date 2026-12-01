package com.scantrader.app

import com.scantrader.app.data.catalog.CardTraderPrices
import com.scantrader.app.data.catalog.MarketPrice
import com.scantrader.app.data.catalog.ScryfallEurPrices
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.network.cardtrader.CardTraderApi
import com.scantrader.app.network.cardtrader.CtBlueprint
import com.scantrader.app.network.cardtrader.CtExpansion
import com.scantrader.app.network.cardtrader.CtProduct
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallGate
import com.scantrader.app.network.scryfall.ScryfallPrices
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketPriceCancelTest {
    @Test
    fun cancelledProposeRethrowsAndDoesNotReturnAQuote() = runBlocking {
        val api = DelayingScryfall()
        val prices = ScryfallEurPrices(ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })))
        val unusedTrader = CardTraderPrices(UnusedTrader(), token = { null })
        val card = IdentifiedCard(
            game = Game.MTG,
            name = "Lightning Bolt",
            setCode = "lea",
            setName = "Limited Edition Alpha",
            collectorNumber = "161",
            scryfallId = "bolt",
        )
        var completed: IdentifiedCard? = null
        var error: Throwable? = null
        val job = async {
            try {
                completed = MarketPrice.propose(
                    card = card,
                    language = CardLanguage.ENGLISH,
                    condition = CardCondition.NEAR_MINT,
                    foil = false,
                    hasCardTraderToken = false,
                    cardTraderPrices = unusedTrader,
                    scryfallEur = prices,
                    englishScryfallId = { _, _ -> error("unused") },
                )
            } catch (t: Throwable) {
                error = t
            }
        }
        withTimeout(1_000) {
            while (!api.started) delay(5)
        }
        job.cancel()
        job.join()
        assertNull(completed)
        assertTrue(error is CancellationException)
        assertTrue(api.started)
        assertTrue(!api.finished)
    }

    private class DelayingScryfall : ScryfallApi {
        @Volatile var started = false
        @Volatile var finished = false

        override suspend fun cardBySetAndNumber(set: String, number: String) = error("unused")
        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String) = error("unused")
        override suspend fun cardById(id: String): ScryfallCard {
            started = true
            delay(5_000)
            finished = true
            return ScryfallCard(
                id = id,
                name = "Lightning Bolt",
                set = "lea",
                setName = "Limited Edition Alpha",
                collectorNumber = "161",
                prices = ScryfallPrices(eur = "99.00"),
            )
        }

        override suspend fun search(query: String, unique: String, page: Int) =
            ScryfallSearchResponse(emptyList())

        override suspend fun namedFuzzy(fuzzy: String) = error("unused")
        override suspend fun namedFuzzyInSet(fuzzy: String, set: String) = error("unused")
    }

    private class UnusedTrader : CardTraderApi {
        override suspend fun expansions(): List<CtExpansion> = error("unused")
        override suspend fun blueprints(expansionId: Int): List<CtBlueprint> = error("unused")
        override suspend fun products(blueprintId: Int, language: String?, foil: Boolean?): Map<String, List<CtProduct>> =
            error("unused")
    }
}
