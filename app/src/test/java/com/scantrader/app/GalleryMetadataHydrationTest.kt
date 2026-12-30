package com.scantrader.app

import android.app.Application
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import com.scantrader.app.network.tcgdex.TcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexCard
import com.scantrader.app.network.tcgdex.TcgdexCardBrief
import com.scantrader.app.vision.CardMeta
import com.scantrader.app.vision.EmbeddingCatalog
import com.scantrader.app.vision.GalleryMatcher
import com.scantrader.app.vision.NeuralPackManager
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class GalleryMetadataHydrationTest {
    private val dim = EmbeddingCatalog.EMBED_DIM
    private lateinit var vision: File

    private class FakeScryfall(val offline: Boolean = false) : ScryfallApi {
        var byIdCalls = 0
        var langCalls = 0
        override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard = error("unused")
        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard {
            langCalls++
            if (offline) throw IOException("offline")
            return ScryfallCard(id = "net-$set-$number-$lang", name = "Lightning Bolt", printedName = "Fulmine", set = set, collectorNumber = number, lang = lang)
        }
        override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse = error("unused")
        override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = error("unused")
        override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = error("unused")
        override suspend fun cardById(id: String): ScryfallCard {
            byIdCalls++
            if (offline) throw IOException("offline")
            return ScryfallCard(id = id, name = "Network Name", set = "net", setName = "Network Set", collectorNumber = "99", lang = "en")
        }
    }

    private class FakeTcgdex(val offline: Boolean = false) : TcgdexApi {
        var calls = 0
        override suspend fun search(lang: String, name: String?, localId: String?): List<TcgdexCardBrief> = error("unused")
        override suspend fun card(lang: String, id: String): TcgdexCard {
            calls++
            if (offline) throw IOException("offline")
            return TcgdexCard(id = id, localId = "99", name = "Network Pika")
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

    private fun catalog(ids: Array<String>, metas: List<CardMeta?>?): EmbeddingCatalog =
        EmbeddingCatalog.create(ids, FloatArray(ids.size * dim) { if (it % dim == 0) 1f else 0f }, dim, metas)

    private suspend fun pack(game: Game): NeuralPackManager {
        val manager = NeuralPackManager(RuntimeEnvironment.getApplication(), OkHttpClient(), openSession = false)
        assertTrue(manager.useOnly(game))
        return manager
    }

    private val parsed = ParsedCardText(nameGuess = null, collectorNumber = null, setCode = null)

    @Test
    fun magicUsesMetadataWithoutCallingScryfall() = runBlocking {
        catalog(arrayOf("sf-1"), listOf(CardMeta("Lightning Bolt", "lea", "Limited Edition Alpha", "161", "https://img/1.jpg")))
            .save(File(vision, "mtg.stcat"))
        val api = FakeScryfall(offline = true)
        val matcher = GalleryMatcher(pack(Game.MTG), ScryfallClient(api), FakeTcgdex(offline = true))
        val cards = matcher.cardsFromRank(Game.MTG, listOf("sf-1" to 0.9f), parsed, printedLang = "en")
        assertEquals(1, cards.size)
        assertEquals("Lightning Bolt", cards[0].name)
        assertEquals("lea", cards[0].setCode)
        assertEquals("Limited Edition Alpha", cards[0].setName)
        assertEquals("161", cards[0].collectorNumber)
        assertEquals("https://img/1.jpg", cards[0].imageUrl)
        assertEquals("sf-1", cards[0].scryfallId)
        assertEquals(0, api.byIdCalls)
    }

    @Test
    fun magicWithoutMetadataFallsBackToScryfall() = runBlocking {
        catalog(arrayOf("sf-1"), null).save(File(vision, "mtg.stcat"))
        val api = FakeScryfall()
        val matcher = GalleryMatcher(pack(Game.MTG), ScryfallClient(api), FakeTcgdex())
        val cards = matcher.cardsFromRank(Game.MTG, listOf("sf-1" to 0.9f), parsed, printedLang = "en")
        assertEquals(1, api.byIdCalls)
        assertEquals("Network Name", cards.single().name)
    }

    @Test
    fun magicMetadataKeepsEnglishNameWhenTheLocalizedLookupFails() = runBlocking {
        catalog(arrayOf("sf-1"), listOf(CardMeta("Lightning Bolt", "lea", "Alpha", "161", "")))
            .save(File(vision, "mtg.stcat"))
        val api = FakeScryfall(offline = true)
        val matcher = GalleryMatcher(pack(Game.MTG), ScryfallClient(api), FakeTcgdex(offline = true))
        val italian = ParsedCardText(nameGuess = "Fulmine", collectorNumber = null, setCode = null)
        val cards = matcher.cardsFromRank(Game.MTG, listOf("sf-1" to 0.9f), italian, printedLang = "it")
        assertEquals("Lightning Bolt", cards.single().name)
        assertEquals(0, api.byIdCalls)
    }

    @Test
    fun magicMetadataUsesThePrintedNameWhenOnline() = runBlocking {
        catalog(arrayOf("sf-1"), listOf(CardMeta("Lightning Bolt", "lea", "Alpha", "161", "")))
            .save(File(vision, "mtg.stcat"))
        val api = FakeScryfall()
        val matcher = GalleryMatcher(pack(Game.MTG), ScryfallClient(api), FakeTcgdex())
        val italian = ParsedCardText(nameGuess = "Fulmine", collectorNumber = null, setCode = null)
        val cards = matcher.cardsFromRank(Game.MTG, listOf("sf-1" to 0.9f), italian, printedLang = "it")
        assertEquals("Fulmine", cards.single().name)
        assertEquals("Fulmine", cards.single().printedName)
        assertEquals(0, api.byIdCalls)
        assertEquals(1, api.langCalls)
    }

    @Test
    fun pokemonUsesMetadataWithoutCallingTcgdex() = runBlocking {
        catalog(arrayOf("base1-58"), listOf(CardMeta("Pikachu", "base1", "Base Set", "58", "https://assets.tcgdex.net/en/base/base1/58/low.webp")))
            .save(File(vision, "pokemon.stcat"))
        val tcg = FakeTcgdex(offline = true)
        val matcher = GalleryMatcher(pack(Game.POKEMON), ScryfallClient(FakeScryfall(offline = true)), tcg)
        val cards = matcher.cardsFromRank(Game.POKEMON, listOf("base1-58" to 0.9f), parsed)
        assertEquals(1, cards.size)
        assertEquals("Pikachu", cards[0].name)
        assertEquals("base1", cards[0].setCode)
        assertEquals("Base Set", cards[0].setName)
        assertEquals("58", cards[0].collectorNumber)
        assertEquals("base1-58", cards[0].tcgdexId)
        assertEquals(0, tcg.calls)
    }

    @Test
    fun pokemonWithoutMetadataFallsBackToTcgdex() = runBlocking {
        catalog(arrayOf("base1-58"), null).save(File(vision, "pokemon.stcat"))
        val tcg = FakeTcgdex()
        val matcher = GalleryMatcher(pack(Game.POKEMON), ScryfallClient(FakeScryfall()), tcg)
        val cards = matcher.cardsFromRank(Game.POKEMON, listOf("base1-58" to 0.9f), parsed)
        assertEquals(1, tcg.calls)
        assertEquals("Network Pika", cards.single().name)
    }

    @Test
    fun manualPokemonImportKeepsMetadata() = runBlocking {
        val source = File(vision, "import-source.stcat")
        catalog(arrayOf("base1-58"), listOf(CardMeta("Pikachu", "base1", "Base Set", "58", ""))).save(source)
        val manager = NeuralPackManager(RuntimeEnvironment.getApplication(), OkHttpClient(), openSession = false)
        assertTrue(manager.importPokemonCatalogFile(source))
        assertTrue(manager.useOnly(Game.POKEMON))
        assertEquals("Pikachu", manager.catalogOrNull(Game.POKEMON)?.metadataFor("base1-58")?.name)
    }
}
