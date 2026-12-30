package com.scantrader.app

import android.app.Application
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallPrices
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import com.scantrader.app.network.tcgdex.TcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexCard
import com.scantrader.app.network.tcgdex.TcgdexCardBrief
import com.scantrader.app.network.tcgdex.TcgdexCardmarket
import com.scantrader.app.network.tcgdex.TcgdexPricing
import com.scantrader.app.vision.CardMeta
import com.scantrader.app.vision.EmbeddingCatalog
import com.scantrader.app.vision.GalleryMatcher
import com.scantrader.app.vision.NeuralPackManager
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Price and Magic variant fetched after a card built from catalog metadata is shown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class GalleryDetailsEnrichmentTest {
    private val dim = EmbeddingCatalog.EMBED_DIM
    private lateinit var vision: File

    private class FakeScryfall(val offline: Boolean = false, val slowMs: Long = 0) : ScryfallApi {
        var byIdCalls = 0
        override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard = error("unused")
        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard = error("unused")
        override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse = error("unused")
        override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = error("unused")
        override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = error("unused")
        override suspend fun cardById(id: String): ScryfallCard {
            byIdCalls++
            if (slowMs > 0) delay(slowMs)
            if (offline) throw IOException("offline")
            return ScryfallCard(
                id = id,
                name = "Network Name",
                set = "sld",
                setName = "Secret Lair",
                collectorNumber = "1",
                lang = "en",
                finishes = listOf("foil", "etched"),
                frameEffects = listOf("showcase"),
                releasedAt = "2021-05-01",
                tcgplayerId = 42,
                prices = ScryfallPrices(eur = "3.50", eurFoil = "4.00"),
            )
        }
    }

    private class FakeTcgdex(val offline: Boolean = false) : TcgdexApi {
        var calls = 0
        override suspend fun search(lang: String, name: String?, localId: String?): List<TcgdexCardBrief> = error("unused")
        override suspend fun card(lang: String, id: String): TcgdexCard {
            calls++
            if (offline) throw IOException("offline")
            return TcgdexCard(
                id = id,
                localId = "58",
                name = "Network Pika",
                pricing = TcgdexPricing(TcgdexCardmarket(avg = 1.2, trend = 1.5)),
            )
        }
    }

    @Before
    fun setUp() {
        vision = File(RuntimeEnvironment.getApplication().filesDir, "vision").apply {
            deleteRecursively()
            mkdirs()
        }
        File(vision, "milo.onnx").writeBytes(byteArrayOf(1))
    }

    private fun catalog(ids: Array<String>, metas: List<CardMeta?>) =
        EmbeddingCatalog.create(ids, FloatArray(ids.size * dim) { if (it % dim == 0) 1f else 0f }, dim, metas)

    private suspend fun pack(game: Game): NeuralPackManager {
        val manager = NeuralPackManager(RuntimeEnvironment.getApplication(), OkHttpClient(), openSession = false)
        assertTrue(manager.useOnly(game))
        return manager
    }

    private val parsed = ParsedCardText(nameGuess = null, collectorNumber = null, setCode = null)

    private suspend fun pokemonFromMetadata(tcg: FakeTcgdex): Pair<GalleryMatcher, com.scantrader.app.data.model.IdentifiedCard> {
        catalog(arrayOf("base1-58"), listOf(CardMeta("Pikachu", "base1", "Base Set", "58", ""))).save(File(vision, "pokemon.stcat"))
        val matcher = GalleryMatcher(pack(Game.POKEMON), ScryfallClient(FakeScryfall()), tcg)
        val card = matcher.cardsFromRank(Game.POKEMON, listOf("base1-58" to 0.9f), parsed).single()
        return matcher to card
    }

    private suspend fun magicFromMetadata(api: FakeScryfall): Pair<GalleryMatcher, com.scantrader.app.data.model.IdentifiedCard> {
        catalog(arrayOf("sf-1"), listOf(CardMeta("Lightning Bolt", "sld", "Secret Lair", "1", ""))).save(File(vision, "mtg.stcat"))
        val matcher = GalleryMatcher(pack(Game.MTG), ScryfallClient(api), FakeTcgdex())
        val card = matcher.cardsFromRank(Game.MTG, listOf("sf-1" to 0.9f), parsed, printedLang = "en").single()
        return matcher to card
    }

    @Test
    fun pokemonGalleryOnlyCardIsShownWithoutPriceAndWithoutNetwork() = runBlocking {
        val tcg = FakeTcgdex(offline = true)
        val (_, card) = pokemonFromMetadata(tcg)
        assertEquals("Pikachu", card.name)
        assertNull(card.priceEur)
        assertEquals(0, tcg.calls)
    }

    @Test
    fun pokemonGalleryOnlyCardGetsCardmarketPriceWhenOnline() = runBlocking {
        val tcg = FakeTcgdex()
        val (matcher, card) = pokemonFromMetadata(tcg)
        assertTrue(matcher.needsDetails(card))
        assertNull(matcher.cachedDetails(card))
        val enriched = matcher.enrichDetails(card)
        assertEquals("1.20", enriched.priceEur)
        assertEquals("EUR", enriched.priceCurrency)
        assertEquals("Cardmarket", enriched.priceSource)
        // Identity and metadata fields stay.
        assertEquals("Pikachu", enriched.name)
        assertEquals("base1-58", enriched.tcgdexId)
        assertEquals(card.visualScore, enriched.visualScore)
        assertEquals(1, tcg.calls)
        // Saving later reuses the fetched price without another call.
        assertEquals("1.20", matcher.cachedDetails(card)?.priceEur)
        assertEquals("1.20", matcher.enrichDetails(card).priceEur)
        assertEquals(1, tcg.calls)
    }

    @Test
    fun pokemonStaysWithoutPriceWhenOffline() = runBlocking {
        val tcg = FakeTcgdex(offline = true)
        val (matcher, card) = pokemonFromMetadata(tcg)
        val enriched = matcher.enrichDetails(card)
        assertEquals(card, enriched)
        assertNull(enriched.priceEur)
        assertNull(matcher.cachedDetails(card))
    }

    @Test
    fun pokemonPriceAlreadyPresentIsKept() = runBlocking {
        val tcg = FakeTcgdex()
        val (matcher, card) = pokemonFromMetadata(tcg)
        val priced = card.copy(priceEur = "9.99", priceSource = "Cardmarket")
        assertFalse(matcher.needsDetails(priced))
        assertEquals("9.99", matcher.enrichDetails(priced).priceEur)
        assertEquals(0, tcg.calls)
    }

    @Test
    fun magicGalleryOnlyCardIsShownWithoutVariantAndWithoutNetwork() = runBlocking {
        val api = FakeScryfall(offline = true)
        val (_, card) = magicFromMetadata(api)
        assertEquals("Lightning Bolt", card.name)
        assertNull(card.finish)
        assertEquals(0, api.byIdCalls)
    }

    @Test
    fun magicGalleryOnlyCardGetsVariantWhenOnline() = runBlocking {
        val api = FakeScryfall()
        val (matcher, card) = magicFromMetadata(api)
        assertTrue(matcher.needsDetails(card))
        val enriched = matcher.enrichDetails(card)
        assertEquals("etched+foil|frame:showcase", enriched.finish)
        assertEquals("etched|frame:showcase", com.scantrader.app.scan.CardFinish.variantOf(enriched.finish))
        assertEquals("42", enriched.tcgplayerId)
        assertEquals("2021-05-01", enriched.releasedAt)
        assertEquals("3.50", enriched.priceEur)
        assertEquals("4.00", enriched.priceEurFoil)
        // The shown name and ids are not replaced by the network card.
        assertEquals("Lightning Bolt", enriched.name)
        assertEquals("sf-1", enriched.scryfallId)
        assertEquals(enriched.finish, matcher.cachedDetails(card)?.finish)
    }

    @Test
    fun magicStaysWithoutVariantWhenOffline() = runBlocking {
        val api = FakeScryfall(offline = true)
        val (matcher, card) = magicFromMetadata(api)
        val enriched = matcher.enrichDetails(card)
        assertEquals(card, enriched)
        assertNull(enriched.finish)
    }

    @Test
    fun slowNetworkDoesNotHoldTheDetailsPastTheTimeout() = runBlocking {
        val api = FakeScryfall(slowMs = 5_000)
        val (matcher, card) = magicFromMetadata(api)
        val started = System.currentTimeMillis()
        val enriched = matcher.enrichDetails(card, timeoutMs = 200)
        assertTrue(System.currentTimeMillis() - started < 3_000)
        assertEquals(card, enriched)
    }
}
