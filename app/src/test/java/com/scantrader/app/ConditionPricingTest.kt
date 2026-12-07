package com.scantrader.app

import com.scantrader.app.data.catalog.CardTraderPrices
import com.scantrader.app.data.catalog.ConditionCaps
import com.scantrader.app.data.catalog.ConditionPricing
import com.scantrader.app.data.catalog.InventoryMarket
import com.scantrader.app.data.catalog.ListingAverage
import com.scantrader.app.data.catalog.MarketListing
import com.scantrader.app.data.catalog.MarketPrice
import com.scantrader.app.data.catalog.PriceSource
import com.scantrader.app.data.catalog.ScryfallEurPrices
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardCondition.DAMAGED
import com.scantrader.app.data.model.CardCondition.HEAVILY_PLAYED
import com.scantrader.app.data.model.CardCondition.MODERATELY_PLAYED
import com.scantrader.app.data.model.CardCondition.NEAR_MINT
import com.scantrader.app.data.model.CardCondition.SLIGHTLY_PLAYED
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.network.cardtrader.CardTraderApi
import com.scantrader.app.network.cardtrader.CtBlueprint
import com.scantrader.app.network.cardtrader.CtExpansion
import com.scantrader.app.network.cardtrader.CtMoney
import com.scantrader.app.network.cardtrader.CtProduct
import com.scantrader.app.network.cardtrader.CtProperties
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallGate
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionPricingTest {
    // --- median of the cheapest listings ---

    @Test
    fun medianOfTheFiveCheapestIgnoresOneOddListing() {
        assertEquals(30, ConditionPricing.medianOfCheapest(listOf(10, 20, 30, 40, 5_000)))
        // Only the five cheapest count: 90 and 100 are left out.
        assertEquals(30, ConditionPricing.medianOfCheapest(listOf(100, 90, 50, 40, 30, 20, 10)))
        assertEquals(15, ConditionPricing.medianOfCheapest(listOf(15)))
        assertNull(ConditionPricing.medianOfCheapest(emptyList()))
    }

    @Test
    fun anEvenCountUsesTheLowerMiddleSoAnOverpricedCopyCannotLiftIt() {
        assertEquals(10, ConditionPricing.medianOfCheapest(listOf(10, 5_000)))
        assertEquals(20, ConditionPricing.medianOfCheapest(listOf(10, 20, 30, 40)))
    }

    // --- condition rule ---

    @Test
    fun sameAsNearMintDropsToItsShare() {
        // NM 0.10 and SP 0.10: SP becomes 80% of NM.
        val out = ConditionPricing.apply(mapOf(NEAR_MINT to 10, SLIGHTLY_PLAYED to 10), ConditionCaps.DEFAULT)
        assertEquals(10, out[NEAR_MINT])
        assertEquals(8, out[SLIGHTLY_PLAYED])
    }

    @Test
    fun aWorseConditionAboveNearMintUsesTheShareOfNearMint() {
        // NM 1.00 and SP 1.50: SP is 80% of NM, not of its own price.
        val out = ConditionPricing.apply(mapOf(NEAR_MINT to 100, SLIGHTLY_PLAYED to 150), ConditionCaps.DEFAULT)
        assertEquals(80, out[SLIGHTLY_PLAYED])
    }

    @Test
    fun aRealPriceUnderTheCapIsKept() {
        val out = ConditionPricing.apply(
            mapOf(NEAR_MINT to 100, SLIGHTLY_PLAYED to 50, HEAVILY_PLAYED to 20),
            ConditionCaps.DEFAULT,
        )
        assertEquals(50, out[SLIGHTLY_PLAYED])
        assertEquals(20, out[HEAVILY_PLAYED])
    }

    @Test
    fun everyDefaultShareIsAppliedOnNearMint() {
        val out = ConditionPricing.apply(
            mapOf(NEAR_MINT to 200, SLIGHTLY_PLAYED to 300, MODERATELY_PLAYED to 300, HEAVILY_PLAYED to 300, DAMAGED to 300),
            ConditionCaps.DEFAULT,
        )
        assertEquals(listOf(200, 160, 130, 100, 70), CardCondition.entries.map { out[it] })
    }

    @Test
    fun aWorseConditionNeverExceedsABetterOne() {
        // MP cap would be 65, but SP really sells at 50.
        val out = ConditionPricing.apply(
            mapOf(NEAR_MINT to 100, SLIGHTLY_PLAYED to 50, MODERATELY_PLAYED to 60),
            ConditionCaps.DEFAULT,
        )
        assertEquals(50, out[MODERATELY_PLAYED])
    }

    @Test
    fun withoutNearMintNothingIsInventedButOrderStillHolds() {
        val out = ConditionPricing.apply(
            mapOf(SLIGHTLY_PLAYED to 50, MODERATELY_PLAYED to 70, DAMAGED to 10),
            ConditionCaps.DEFAULT,
        )
        assertNull(out[NEAR_MINT])
        assertEquals(50, out[SLIGHTLY_PLAYED])
        assertEquals(50, out[MODERATELY_PLAYED])
        assertEquals(10, out[DAMAGED])
        assertNull(out[HEAVILY_PLAYED])
    }

    @Test
    fun customSharesAreUsed() {
        val caps = ConditionCaps(slightlyPlayed = 50, moderatelyPlayed = 40, heavilyPlayed = 30, poor = 10)
        val out = ConditionPricing.apply(mapOf(NEAR_MINT to 100, SLIGHTLY_PLAYED to 100), caps)
        assertEquals(50, out[SLIGHTLY_PLAYED])
    }

    @Test
    fun sharesStayOrderedWhenOneIsChanged() {
        val raised = ConditionCaps.DEFAULT.withPercent(HEAVILY_PLAYED, 90)
        assertEquals(ConditionCaps(90, 90, 90, 35), raised)
        val lowered = ConditionCaps.DEFAULT.withPercent(SLIGHTLY_PLAYED, 40)
        assertEquals(ConditionCaps(40, 40, 40, 35), lowered)
        assertEquals(ConditionCaps(1, 1, 1, 1), ConditionCaps.DEFAULT.withPercent(SLIGHTLY_PLAYED, -5))
        assertEquals(ConditionCaps.DEFAULT, ConditionCaps.DEFAULT.withPercent(NEAR_MINT, 10))
        assertEquals(ConditionCaps(70, 70, 60, 60), ConditionCaps(70, 90, 60, 80).normalized())
        assertEquals(ConditionCaps(80, 65, 50, 35), ConditionCaps.DEFAULT)
    }

    // --- listings -> quote ---

    @Test
    fun fewOverpricedSlightlyPlayedListingsDoNotBeatNearMint() {
        val listings = listOf(
            MarketListing(100, "EUR", "en", "Near Mint", false),
            MarketListing(110, "EUR", "en", "Near Mint", false),
            MarketListing(120, "EUR", "en", "Near Mint", false),
            MarketListing(400, "EUR", "en", "Slightly Played", false),
        )
        val nm = ListingAverage.bestForCondition(listings, "en", NEAR_MINT, false, ConditionCaps.DEFAULT)
        val sp = ListingAverage.bestForCondition(listings, "en", SLIGHTLY_PLAYED, false, ConditionCaps.DEFAULT)
        assertEquals("1.10", nm?.amount)
        assertEquals("0.88", sp?.amount)
        assertEquals("CardTrader", sp?.source)
        assertNull(ListingAverage.bestForCondition(listings, "en", MODERATELY_PLAYED, false, ConditionCaps.DEFAULT))
    }

    @Test
    fun poorListingsPriceTheDamagedCondition() {
        val listings = listOf(
            MarketListing(100, "EUR", "en", "Near Mint", false),
            MarketListing(90, "EUR", "en", "Poor", false),
        )
        assertEquals(
            "0.35",
            ListingAverage.bestForCondition(listings, "en", DAMAGED, false, ConditionCaps.DEFAULT)?.amount,
        )
    }

    @Test
    fun cardTraderQuoteUsesTheSavedShares() = runBlocking {
        val api = FakeTrader(
            listOf(
                product(100, "Near Mint"),
                product(100, "Slightly Played"),
            ),
        )
        val card = IdentifiedCard(
            game = Game.RIFTBOUND,
            name = "Card",
            setCode = "ogn",
            setName = "Origins",
            collectorNumber = "1",
            ctBlueprintId = 1,
        )
        val defaults = CardTraderPrices(api) { "token" }
        assertEquals("0.80", defaults.quote(card, CardLanguage.ENGLISH, SLIGHTLY_PLAYED, false)?.amount)
        val custom = CardTraderPrices(api, conditionCaps = { ConditionCaps(60, 50, 40, 30) }) { "token" }
        assertEquals("0.60", custom.quote(card, CardLanguage.ENGLISH, SLIGHTLY_PLAYED, false)?.amount)
        assertEquals("1.00", custom.quote(card, CardLanguage.ENGLISH, NEAR_MINT, false)?.amount)
    }

    // --- price source ---

    @Test
    fun priceSourceOptionsPerGame() {
        assertEquals(
            listOf(PriceSource.AUTO, PriceSource.CARDTRADER, PriceSource.SCRYFALL),
            PriceSource.optionsFor(Game.MTG),
        )
        assertEquals(listOf(PriceSource.CARDMARKET), PriceSource.optionsFor(Game.POKEMON))
        for (game in listOf(Game.ONE_PIECE, Game.RIFTBOUND, Game.YUGIOH, Game.DRAGON_BALL, Game.UNION_ARENA)) {
            assertEquals(listOf(PriceSource.CARDTRADER), PriceSource.optionsFor(game))
        }
        assertFalse(Game.OTHER in PriceSource.GAMES)
        assertEquals(PriceSource.AUTO, PriceSource.parse(Game.MTG, null))
        assertEquals(PriceSource.SCRYFALL, PriceSource.parse(Game.MTG, "SCRYFALL"))
        assertEquals(PriceSource.AUTO, PriceSource.parse(Game.MTG, "CARDMARKET"))
        assertEquals(PriceSource.CARDMARKET, PriceSource.parse(Game.POKEMON, "garbage"))
        assertTrue(PriceSource.ignoresCondition("Scryfall"))
        assertTrue(PriceSource.ignoresCondition("Scryfall (circa)"))
        assertTrue(PriceSource.ignoresCondition("Cardmarket"))
        assertFalse(PriceSource.ignoresCondition("CardTrader"))
        assertTrue(PriceSource.describe(Game.MTG, PriceSource.SCRYFALL).contains("non cambia con la condizione"))
    }

    @Test
    fun magicScryfallSourceSkipsCardTraderEvenWithAToken() = runBlocking {
        val trader = FakeTrader(listOf(product(500, "Near Mint", mtg = true)))
        val priced = propose(magicCard(), PriceSource.SCRYFALL, trader, hasToken = true)
        assertEquals("2.00", priced.priceEur)
        assertEquals("Scryfall", priced.priceSource)
        assertEquals(0, trader.calls)
    }

    @Test
    fun magicAutoWithTokenUsesCardTraderAndWithoutTokenScryfall() = runBlocking {
        val trader = FakeTrader(listOf(product(500, "Near Mint", mtg = true)))
        val withToken = propose(magicCard(), PriceSource.AUTO, trader, hasToken = true)
        assertEquals("5.00", withToken.priceEur)
        assertEquals("CardTrader", withToken.priceSource)
        val noToken = propose(magicCard(), PriceSource.AUTO, FakeTrader(emptyList()), hasToken = false, token = null)
        assertEquals("Scryfall", noToken.priceSource)
    }

    @Test
    fun magicCardTraderWithoutNearMintFallsBackToScryfall() = runBlocking {
        val trader = FakeTrader(listOf(product(300, "Slightly Played", mtg = true)))
        val priced = propose(magicCard(), PriceSource.CARDTRADER, trader, hasToken = true)
        assertEquals("2.00", priced.priceEur)
        assertEquals("Scryfall", priced.priceSource)
        assertTrue(trader.calls > 0)
    }

    @Test
    fun magicScryfallWithoutAPriceFallsBackToCardTrader() = runBlocking {
        val trader = FakeTrader(listOf(product(500, "Near Mint", mtg = true)))
        val card = magicCard().copy(priceEur = null, priceSource = null)
        val priced = propose(card, PriceSource.SCRYFALL, trader, hasToken = true)
        assertEquals("5.00", priced.priceEur)
        assertEquals("CardTrader", priced.priceSource)
    }

    // --- collection refresh for CardTrader-catalog games ---

    @Test
    fun yugiohDragonBallAndUnionArenaArePricedFromTheirBlueprint() = runBlocking {
        for (game in listOf(Game.YUGIOH, Game.DRAGON_BALL, Game.UNION_ARENA)) {
            val trader = FakeTrader(listOf(product(250, "Near Mint")))
            val card = IdentifiedCard(game = game, name = "Card", setCode = "set", setName = "Set", collectorNumber = "001")
            val asked = mutableListOf<Game>()
            val result = InventoryMarket.quote(
                card = card,
                language = CardLanguage.ENGLISH,
                condition = NEAR_MINT,
                foil = false,
                hasCardTraderToken = true,
                cardTraderPrices = CardTraderPrices(trader) { "token" },
                scryfallEur = scryfallPrices(),
                englishScryfallId = { _, _ -> null },
                pokemon = { _, _ -> error("unused") },
                ctGameBlueprint = { asked += it.game; 1 },
            )
            assertEquals(listOf(game), asked)
            assertTrue(result is InventoryMarket.Result.Priced)
            val priced = (result as InventoryMarket.Result.Priced).card
            assertEquals("2.50", priced.priceEur)
            assertEquals("CardTrader", priced.priceSource)
            val noToken = InventoryMarket.quote(
                card = card,
                language = CardLanguage.ENGLISH,
                condition = NEAR_MINT,
                foil = false,
                hasCardTraderToken = false,
                cardTraderPrices = CardTraderPrices(trader) { null },
                scryfallEur = scryfallPrices(),
                englishScryfallId = { _, _ -> null },
                pokemon = { _, _ -> error("unused") },
                ctGameBlueprint = { error("unused") },
            )
            assertEquals(InventoryMarket.Result.NeedsToken, noToken)
        }
    }

    @Test
    fun dragonBallBlueprintIsFoundInItsOwnGame() = runBlocking {
        val api = object : CardTraderApi {
            override suspend fun expansions() = listOf(
                CtExpansion(1, 15, "bt1", "One Piece BT1"),
                CtExpansion(2, 9, "bt1", "Galactic Battle"),
            )
            override suspend fun blueprints(expansionId: Int) = when (expansionId) {
                1 -> listOf(CtBlueprint(id = 11, name = "Card", fixedProperties = mapOf("collector_number" to "BT1-001")))
                2 -> listOf(CtBlueprint(id = 22, name = "Card", fixedProperties = mapOf("collector_number" to "BT1-001")))
                else -> emptyList()
            }
            override suspend fun products(blueprintId: Int, language: String?, foil: Boolean?) =
                emptyMap<String, List<CtProduct>>()
        }
        val card = IdentifiedCard(game = Game.DRAGON_BALL, name = "Card", setCode = "bt1", setName = "BT1", collectorNumber = "BT1-001")
        assertEquals(22, CardTraderPrices(api) { "token" }.ctGameBlueprintId(card))
        assertNull(CardTraderPrices(api) { null }.ctGameBlueprintId(card))
        assertNull(CardTraderPrices(api) { "token" }.ctGameBlueprintId(card.copy(game = Game.MTG)))
    }

    // --- helpers ---

    private fun magicCard() = IdentifiedCard(
        game = Game.MTG,
        name = "Lightning Bolt",
        setCode = "m10",
        setName = "Magic 2010",
        collectorNumber = "146",
        scryfallId = "bolt",
        priceEur = "2.00",
        priceCurrency = "EUR",
        priceSource = "Scryfall",
    )

    private suspend fun propose(
        card: IdentifiedCard,
        source: PriceSource,
        trader: FakeTrader,
        hasToken: Boolean,
        token: String? = "token",
    ): IdentifiedCard = MarketPrice.propose(
        card = card,
        language = CardLanguage.ENGLISH,
        condition = NEAR_MINT,
        foil = false,
        hasCardTraderToken = hasToken,
        cardTraderPrices = CardTraderPrices(trader, expansionResolver = null) { token },
        scryfallEur = scryfallPrices(),
        englishScryfallId = { _, _ -> null },
        mtgSource = source,
    )

    private fun scryfallPrices() =
        ScryfallEurPrices(ScryfallClient(NoPriceScryfall(), ScryfallGate(minSpacingMs = 0L, now = { 0L })))

    private class NoPriceScryfall : ScryfallApi {
        override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard = error("offline")
        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard = error("offline")
        override suspend fun cardById(id: String): ScryfallCard = error("offline")
        override suspend fun search(query: String, unique: String, page: Int) = ScryfallSearchResponse(emptyList())
        override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = error("offline")
        override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = error("offline")
    }

    /** Magic blueprint 1 in expansion `m10`; listings as given. */
    private class FakeTrader(private val listings: List<CtProduct>) : CardTraderApi {
        var calls = 0
        override suspend fun expansions(): List<CtExpansion> {
            calls++
            return listOf(CtExpansion(7, 1, "m10", "Magic 2010"))
        }
        override suspend fun blueprints(expansionId: Int): List<CtBlueprint> {
            calls++
            return listOf(CtBlueprint(id = 1, name = "Lightning Bolt", scryfallId = "bolt"))
        }
        override suspend fun products(blueprintId: Int, language: String?, foil: Boolean?): Map<String, List<CtProduct>> {
            calls++
            return mapOf(blueprintId.toString() to listings)
        }
    }

    private fun product(cents: Int, condition: String, mtg: Boolean = false) = CtProduct(
        price = CtMoney(cents = cents, currency = "EUR"),
        quantity = 1,
        properties = if (mtg) {
            CtProperties(condition = condition, mtgLanguage = "en", mtgFoil = false)
        } else {
            CtProperties(condition = condition, riftboundLanguage = "en", riftboundFoil = false, onepieceLanguage = "en")
        },
    )
}
