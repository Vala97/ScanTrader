package com.scantrader.app

import com.scantrader.app.data.catalog.CatalogLookup
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallFace
import com.scantrader.app.network.scryfall.ScryfallGate
import com.scantrader.app.network.scryfall.ScryfallSearchResponse
import com.scantrader.app.network.tcgdex.TcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexCard
import com.scantrader.app.network.tcgdex.TcgdexCardBrief
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class CatalogLookupTest {
    @Test
    fun italianPrintedNameResolvesThenCollector64IsMorningtide() = runBlocking {
        val queries = mutableListOf<String>()
        var fuzzyCalls = 0
        val italian = ScryfallCard(
            id = "znc-it",
            name = "Frogtosser Banneret",
            printedName = "Stendardiere del Lancio della Rana",
            set = "znc",
            setName = "Zendikar Rising Commander",
            collectorNumber = "43",
        )
        val morningtide = ScryfallCard(
            id = "mor-64",
            name = "Frogtosser Banneret",
            set = "mor",
            setName = "Morningtide",
            collectorNumber = "64",
        )
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard =
                error("unused")

            override suspend fun cardBySetNumberLang(
                set: String,
                number: String,
                lang: String,
            ): ScryfallCard = error("unused")

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
                queries += query
                val q = query.lowercase()
                if (q.contains("cn:64") && q.contains("!\"frogtosser banneret\"")) {
                    return ScryfallSearchResponse(listOf(morningtide))
                }
                // lang:it !"…" is the printed_name search. The English name: field misses.
                if (q.contains("lang:it") && q.contains("!\"stendardiere del lancio della rana\"")) {
                    return ScryfallSearchResponse(listOf(italian))
                }
                throw notFound()
            }

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard {
                fuzzyCalls++
                throw notFound()
            }

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw notFound()
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            object : TcgdexApi {
                override suspend fun search(
                    lang: String,
                    name: String?,
                    localId: String?,
                ): List<TcgdexCardBrief> = emptyList()

                override suspend fun card(lang: String, id: String): TcgdexCard = error("unused")
            },
        )
        val parsed = ParsedCardText(
            nameGuess = "Stendardiere del Lancio della Rana 1W",
            collectorNumber = "64",
            setCode = null,
        )
        val hits = lookup.identify(Game.MTG, parsed)
        assertEquals(1, hits.size)
        assertEquals("64", hits[0].collectorNumber)
        assertEquals("mor", hits[0].setCode)
        assertEquals("Morningtide", hits[0].setName)
        assertEquals("Stendardiere del Lancio della Rana", hits[0].name)
        assertEquals("Frogtosser Banneret", hits[0].catalogName)
        assertEquals("mor-64", hits[0].scryfallId)
        assertEquals(null, hits[0].catalogScryfallId)
        assertTrue(fuzzyCalls >= 1)
        assertTrue(queries.any { it.contains("lang:it") && it.contains("!\"") })
        val printedAt = queries.indexOfFirst { it.contains("lang:it") && it.contains("!\"Stendardiere") }
        val morningtideAt = queries.indexOfFirst { it.contains("cn:64") && it.contains("Frogtosser Banneret") }
        assertTrue(printedAt >= 0 && morningtideAt > printedAt)
    }

    @Test
    fun unknownPrintedSetUsesTheCardCountAsADirectId() = runBlocking {
        val cardCalls = mutableListOf<String>()
        val searchCalls = mutableListOf<String>()
        val tcgdex = object : TcgdexApi {
            override suspend fun search(
                lang: String,
                name: String?,
                localId: String?,
            ): List<TcgdexCardBrief> {
                searchCalls += "$lang name=${name.orEmpty()} localId=${localId.orEmpty()}"
                return emptyList()
            }

            override suspend fun card(lang: String, id: String): TcgdexCard {
                cardCalls += "$lang:$id"
                if (id == "base1-52") {
                    return TcgdexCard(
                        id = "base1-52",
                        localId = "52",
                        name = "Machop",
                        image = "https://assets.tcgdex.net/$lang/base1/52",
                        set = com.scantrader.app.network.tcgdex.TcgdexSet(
                            id = "base1",
                            name = "Base Set",
                            cardCount = com.scantrader.app.network.tcgdex.TcgdexCardCount(official = 102),
                        ),
                    )
                }
                throw notFound()
            }
        }
        val lookup = CatalogLookup(
            ScryfallClient(unusedScryfall(), ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            tcgdex,
        )
        val hits = lookup.identify(
            Game.POKEMON,
            ParsedCardText(nameGuess = "Machop", collectorNumber = "52", setCode = "wird", setCardCount = 102),
        )
        assertTrue(searchCalls.isNotEmpty())
        assertTrue(searchCalls.all { it.contains("name=Machop") && it.endsWith("localId=") })
        assertTrue(cardCalls.isNotEmpty())
        assertTrue(cardCalls.all { it.endsWith(":base1-52") || it.endsWith(":base1-052") })
        assertTrue(cardCalls.none { it.contains("wird") })
        assertEquals("Machop", hits.first().name)
        assertEquals("base1", hits.first().setCode)
        assertEquals("52", hits.first().collectorNumber)
    }

    @Test
    fun cherubiWithPrintedTotal128RanksTheNameOverOtherNumberSixes() = runBlocking {
        val cardCalls = mutableListOf<String>()
        val searchCalls = mutableListOf<String>()
        val tcgdex = object : TcgdexApi {
            override suspend fun search(
                lang: String,
                name: String?,
                localId: String?,
            ): List<TcgdexCardBrief> {
                searchCalls += "$lang name=${name.orEmpty()} localId=${localId.orEmpty()}"
                if (!localId.isNullOrBlank()) {
                    return listOf(
                        TcgdexCardBrief("pop9-6", "6", "Buizel"),
                        TcgdexCardBrief("pop7-6", "6", "Delibird"),
                        TcgdexCardBrief("pop8-6", "6", "Cherrim"),
                    )
                }
                if (name.equals("Cherubi", ignoreCase = true)) {
                    return listOf(
                        TcgdexCardBrief("30th-006", "006", "Cherubi"),
                        TcgdexCardBrief("bw8-6", "6", "Cherubi"),
                        TcgdexCardBrief("pop9-6", "6", "Buizel"),
                    )
                }
                return emptyList()
            }

            override suspend fun card(lang: String, id: String): TcgdexCard {
                cardCalls += "$lang:$id"
                return when (id) {
                    "30th-006", "30th-6" -> TcgdexCard(
                        id = "30th-006",
                        localId = "006",
                        name = "Cherubi",
                        image = "https://assets.tcgdex.net/$lang/me/30th/006",
                        set = com.scantrader.app.network.tcgdex.TcgdexSet(
                            id = "30th",
                            name = "30th Celebration",
                            cardCount = com.scantrader.app.network.tcgdex.TcgdexCardCount(official = 128),
                        ),
                    )
                    "bw8-6" -> TcgdexCard(
                        id = "bw8-6",
                        localId = "6",
                        name = "Cherubi",
                        image = "https://assets.tcgdex.net/$lang/bw/bw8/6",
                        set = com.scantrader.app.network.tcgdex.TcgdexSet(
                            id = "bw8",
                            name = "Plasma Storm",
                            cardCount = com.scantrader.app.network.tcgdex.TcgdexCardCount(official = 135),
                        ),
                    )
                    "pop9-6" -> TcgdexCard(
                        id = "pop9-6",
                        localId = "6",
                        name = "Buizel",
                        set = com.scantrader.app.network.tcgdex.TcgdexSet(id = "pop9", name = "POP Series 9"),
                    )
                    else -> throw notFound()
                }
            }
        }
        val lookup = CatalogLookup(
            ScryfallClient(unusedScryfall(), ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            tcgdex,
        )
        val hits = lookup.identify(
            Game.POKEMON,
            ParsedCardText(nameGuess = "Cherubi", collectorNumber = "6", setCode = null, setCardCount = 128),
        )
        assertTrue(searchCalls.any { it.contains("name=Cherubi") && it.endsWith("localId=") })
        assertTrue(searchCalls.none { it.contains("localId=6") || it.contains("localId=006") })
        assertTrue(cardCalls.none { it.contains("pop") })
        assertEquals("Cherubi", hits.first().name)
        assertEquals("30th", hits.first().setCode)
        assertEquals("006", hits.first().collectorNumber)
        assertTrue(hits.none { it.name == "Buizel" || it.name == "Delibird" || it.name == "Cherrim" })
    }

    @Test
    fun raveningWargRejectsHob36AndUsesTheSetNameSearch() = runBlocking {
        val idCalls = mutableListOf<String>()
        val queries = mutableListOf<String>()
        val elrond = ScryfallCard(
            id = "elrond",
            name = "Elrond, Moon-Reader",
            set = "hob",
            setName = "The Hobbit",
            collectorNumber = "36",
        )
        val warg = ScryfallCard(
            id = "warg",
            name = "Ravening Warg",
            set = "hob",
            setName = "The Hobbit",
            collectorNumber = "80",
        )
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                idCalls += "$set/$number"
                if (set == "hob" && number == "36") return elrond
                throw notFound()
            }

            override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard =
                error("unused")

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
                queries += query
                if (query.contains("set:hob") && query.contains("Ravening Warg")) {
                    return ScryfallSearchResponse(listOf(warg))
                }
                throw notFound()
            }

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = throw notFound()

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw notFound()
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
        )
        val misread = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Ravening Warg", collectorNumber = "36", setCode = "hob"),
        )
        assertEquals("Ravening Warg", misread.first().name)
        assertEquals("hob", misread.first().setCode)
        assertEquals("80", misread.first().collectorNumber)
        assertTrue(misread.none { it.name.contains("Elrond") })
        assertTrue(idCalls.contains("hob/36"))
        assertTrue(queries.any { it.contains("set:hob") && it.contains("!\"Ravening Warg\"") })

        idCalls.clear()
        val implausible = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Ravening Warg", collectorNumber = "2036", setCode = "hob"),
        )
        assertEquals("Ravening Warg", implausible.first().name)
        assertEquals("80", implausible.first().collectorNumber)
        assertTrue(idCalls.none { it.endsWith("/2036") || it.endsWith("/2026") })

        val missingNumber = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Ravening Warg", collectorNumber = null, setCode = "hob"),
        )
        assertEquals("Ravening Warg", missingNumber.first().name)
        assertEquals("hob", missingNumber.first().setCode)
        assertEquals("80", missingNumber.first().collectorNumber)
    }

    @Test
    fun setAndNumberHitIsKeptForTheImageWhenTheOcrNameFindsNothing() = runBlocking {
        val glade = ScryfallCard(
            id = "f9ae7693-a6b5-42f8-9f05-c0643b95a710",
            name = "You Happen On a Glade",
            set = "afr",
            setName = "Adventures in the Forgotten Realms",
            collectorNumber = "214",
        )
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                if (set == "afr" && number == "214") return glade
                throw notFound()
            }

            override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard =
                throw notFound()

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse = throw notFound()

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = throw notFound()

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw notFound()
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
        )
        // The OCR title names another card. Set+number is not vetoed: it stays, at
        // the low id-only score, so the gallery can confirm it.
        val hits = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Ravening Warg", collectorNumber = "214", setCode = "afr"),
        )
        assertEquals(1, hits.size)
        assertEquals("You Happen On a Glade", hits.first().name)
        assertEquals("214", hits.first().collectorNumber)
        assertTrue((hits.first().ocrScore ?: 1f) < 0.8f)
    }

    @Test
    fun goblinTownUsesHob65AndDoesNotSearchNchar() = runBlocking {
        val idCalls = mutableListOf<String>()
        val fuzzyCalls = mutableListOf<String>()
        val fuzzySetCalls = mutableListOf<String>()
        val queries = mutableListOf<String>()
        val goblinTown = ScryfallCard(
            id = "goblin-town",
            name = "Down, Down to Goblin-town",
            set = "hob",
            setName = "The Hobbit",
            collectorNumber = "65",
        )
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                idCalls += "$set/$number"
                if (set == "hob" && number == "65") return goblinTown
                throw notFound()
            }

            override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard =
                error("unused")

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
                queries += query
                if (query.contains("set:hob") && query.contains("name:/gobli/")) {
                    return ScryfallSearchResponse(listOf(goblinTown))
                }
                throw notFound()
            }

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard {
                fuzzyCalls += fuzzy
                throw notFound()
            }

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard {
                fuzzySetCalls += "$set:$fuzzy"
                if (set == "hob" && (fuzzy == "Goblir" || fuzzy == "Goblin-town")) return goblinTown
                throw notFound()
            }
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
        )
        val top = """
            HOB*EN
            O65
            nchar
            1 life.
            Target
            token
            Goblir
        """.trimIndent()
        val parsed = com.scantrader.app.scan.OcrParser.parse(
            rawText = """
                HOB*EN
                TH &O2026 Wizards of the
                O65
                nchantment - Saga
                Goblin Army creature
                Goblir
            """.trimIndent(),
            game = Game.MTG,
            bottomPriorityText = "zards of the",
            namePriorityText = top,
        )
        val hits = lookup.identify(Game.MTG, parsed)
        assertEquals("Down, Down to Goblin-town", hits.first().name)
        assertEquals("hob", hits.first().setCode)
        assertEquals("65", hits.first().collectorNumber)
        assertTrue(idCalls.contains("hob/65"))
        assertTrue(fuzzyCalls.none { it.equals("nchar", ignoreCase = true) })

        val partial = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Goblin-town", collectorNumber = null, setCode = "hob"),
        )
        assertEquals("Down, Down to Goblin-town", partial.first().name)
        assertEquals("hob", partial.first().setCode)
        assertTrue(fuzzySetCalls.any { it == "hob:Goblin-town" })

        fuzzyCalls.clear()
        val fragment = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "nchar", collectorNumber = "65", setCode = "hob"),
        )
        // `nchar` is not a title. The hob/65 printing is not dropped for it: it comes
        // back at the low id-only score and the gallery / gate decide.
        assertTrue(fragment.size <= 1)
        assertTrue(fragment.all { it.collectorNumber == "65" && (it.ocrScore ?: 1f) < 0.8f })
        assertTrue(fuzzyCalls.none { it.equals("nchar", ignoreCase = true) })
        assertTrue(fuzzySetCalls.none { it.contains("nchar") })
    }

    @Test
    fun smittenSwordmasterUsesEld105ItalianFace() = runBlocking {
        val idCalls = mutableListOf<String>()
        val langCalls = mutableListOf<String>()
        val english = ScryfallCard(
            id = "eld-105",
            name = "Smitten Swordmaster // Curry Favor",
            set = "eld",
            setName = "Throne of Eldraine",
            collectorNumber = "105",
            cardFaces = listOf(
                ScryfallFace(name = "Smitten Swordmaster"),
                ScryfallFace(name = "Curry Favor"),
            ),
        )
        val italian = english.copy(
            id = "eld-105-it",
            lang = "it",
            cardFaces = listOf(
                ScryfallFace(name = "Smitten Swordmaster", printedName = "Maestro di Spada Invaghito"),
                ScryfallFace(name = "Curry Favor", printedName = "Conquistare il Favore"),
            ),
        )
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                idCalls += "$set/$number"
                if (set == "eld" && number == "105") return english
                throw notFound()
            }

            override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard {
                langCalls += "$set/$number/$lang"
                if (set == "eld" && number == "105" && lang == "it") return italian
                if (set == "eld" && number == "105" && lang == "en") return english
                throw notFound()
            }

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse = throw notFound()

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = throw notFound()

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw notFound()
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
        )
        val parsed = com.scantrader.app.scan.OcrParser.parse(
            rawText = "Maestro di Spada Invaghi",
            game = Game.MTG,
            bottomPriorityText = "105/269 C\nELDITTAYLOR INGNARSSON",
            namePriorityText = "Maestro di Spada Invaghi",
        )
        assertEquals("eld", parsed.setCode)
        assertEquals("105", parsed.collectorNumber)
        assertEquals("it", parsed.printedLang)
        val hits = lookup.identify(Game.MTG, parsed)
        assertEquals("Maestro di Spada Invaghito // Conquistare il Favore", hits.first().name)
        assertEquals("Smitten Swordmaster // Curry Favor", hits.first().catalogName)
        assertEquals("eld-105-it", hits.first().scryfallId)
        assertEquals("eld-105", hits.first().catalogScryfallId)
        assertEquals("eld", hits.first().setCode)
        assertEquals("105", hits.first().collectorNumber)
        assertTrue(idCalls.contains("eld/105"))
        assertTrue(langCalls.contains("eld/105/it"))
        assertTrue(hits.none { it.name.contains("Elrond") })
    }

    @Test
    fun unknownSetCodeIsNotQueried() = runBlocking {
        val idCalls = mutableListOf<String>()
        val queries = mutableListOf<String>()
        val teoria = ScryfallCard(
            id = "fra-34-it",
            name = "Perfected Contemplation",
            printedName = "Teoria Perfezionata",
            set = "fra",
            setName = "Final Fantasy",
            collectorNumber = "34",
            lang = "it",
        )
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                idCalls += "$set/$number"
                throw notFound()
            }

            override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard {
                if (set == "fra" && number == "34" && lang == "en") {
                    return teoria.copy(id = "fra-34", lang = "en", printedName = null, name = "Perfected Contemplation")
                }
                throw notFound()
            }

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
                queries += query
                if (query.contains("set:div")) error("invalid set reached Scryfall: $query")
                if (query.contains("cn:34") && query.contains("Teoria Perfezionata")) {
                    return ScryfallSearchResponse(listOf(teoria))
                }
                throw notFound()
            }

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = throw notFound()

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard {
                if (set.equals("div", ignoreCase = true)) error("invalid set reached Scryfall")
                throw notFound()
            }
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
        )
        val hits = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Teoria Perfezionata", collectorNumber = "34", setCode = "div"),
        )
        assertEquals("Teoria Perfezionata", hits.single().name)
        assertEquals("fra", hits.single().setCode)
        assertEquals("34", hits.single().collectorNumber)
        assertEquals("it", hits.single().catalogLang)
        assertTrue(idCalls.none { it.startsWith("div/") })
        assertTrue(queries.none { it.contains("set:div") })
        assertTrue(queries.any { it.contains("cn:34") })
    }

    @Test
    fun mirkwoodStemWithoutANumberDoesNotPickTheFirstCard() = runBlocking {
        val mirkwood = scry("Mirkwood", "188")
        val meditator = scry("Mirkwood Meditator", "48")
        val nurturer = scry("Mirkwood Nurturer", "160")
        val pathmaker = scry("Mirkwood Pathmaker", "129")
        val hob = listOf(mirkwood, meditator, nurturer, pathmaker)
        val lookup = CatalogLookup(ScryfallClient(hobApi(hob), ScryfallGate(minSpacingMs = 0L, now = { 0L })), emptyTcgdex())
        val ambiguous = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Mirkwood", collectorNumber = null, setCode = "hob"),
        )
        assertTrue(ambiguous.isEmpty() || ambiguous.single().name == "Mirkwood")
        assertTrue(ambiguous.none { it.collectorNumber == "48" })

        val short = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Mirkw", collectorNumber = null, setCode = "hob"),
        )
        assertTrue(short.isEmpty())

        val byNumber = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Mirkwood", collectorNumber = "48", setCode = "hob"),
        )
        assertEquals("Mirkwood Meditator", byNumber.single().name)
        assertEquals("48", byNumber.single().collectorNumber)

        val ownNumber = lookup.identify(
            Game.MTG,
            ParsedCardText(nameGuess = "Mirkwood", collectorNumber = "188", setCode = "hob"),
        )
        assertEquals("Mirkwood", ownNumber.single().name)
        assertEquals("188", ownNumber.single().collectorNumber)
    }

    @Test
    fun timeoutThenExactSetAndLangBeforeGivingUp() = runBlocking {
        val italian = ScryfallCard(
            id = "trk-267-it",
            name = "Replication Specialist",
            printedName = "Macchina Replicatrice",
            set = "trk",
            setName = "Star Trek",
            collectorNumber = "267",
            lang = "it",
        )
        val english = italian.copy(id = "trk-267", printedName = null, lang = "en")
        var bareCalls = 0
        var langCalls = mutableListOf<String>()
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                bareCalls++
                delay(80)
                throw notFound()
            }

            override suspend fun cardBySetNumberLang(
                set: String,
                number: String,
                lang: String,
            ): ScryfallCard {
                langCalls += lang
                return if (lang == "it") italian else english
            }

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse =
                error("unused")

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = error("unused")

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard =
                error("unused")
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
            networkTimeoutMs = 30,
            exactTimeoutMs = 2_000,
        )
        val hits = lookup.identify(
            Game.MTG,
            ParsedCardText(
                nameGuess = "Macchina Replicatrice",
                collectorNumber = "267",
                setCode = "trk",
                printedLang = "it",
            ),
        )
        assertEquals("Macchina Replicatrice", hits.single().name)
        assertEquals("trk", hits.single().setCode)
        assertEquals("267", hits.single().collectorNumber)
        assertEquals(listOf("it"), langCalls.take(1))
        assertEquals(1, bareCalls)
    }

    @Test
    fun exactLookupFallsBackToSetAndNumberWhenLangMisses() = runBlocking {
        val english = ScryfallCard(
            id = "trk-267",
            name = "Replication Specialist",
            set = "trk",
            setName = "Star Trek",
            collectorNumber = "267",
            lang = "en",
        )
        var bareCalls = 0
        var langCalls = 0
        val api = object : ScryfallApi {
            override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard {
                bareCalls++
                if (bareCalls == 1) {
                    delay(80)
                    throw notFound()
                }
                assertEquals("trk", set)
                assertEquals("267", number)
                return english
            }

            override suspend fun cardBySetNumberLang(
                set: String,
                number: String,
                lang: String,
            ): ScryfallCard {
                langCalls++
                throw notFound()
            }

            override suspend fun cardById(id: String): ScryfallCard = error("unused")

            override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse =
                error("unused")

            override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = error("unused")

            override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard =
                error("unused")
        }
        val lookup = CatalogLookup(
            ScryfallClient(api, ScryfallGate(minSpacingMs = 0L, now = { 0L })),
            emptyTcgdex(),
            networkTimeoutMs = 30,
            exactTimeoutMs = 2_000,
        )
        val hits = lookup.identify(
            Game.MTG,
            ParsedCardText(
                nameGuess = "Replication Specialist",
                collectorNumber = "267",
                setCode = "trk",
                printedLang = "it",
            ),
        )
        assertEquals("Replication Specialist", hits.single().name)
        assertTrue(langCalls >= 1)
        assertEquals(2, bareCalls)
    }

    private fun scry(name: String, number: String) = ScryfallCard(
        id = "hob-$number",
        name = name,
        set = "hob",
        setName = "The Hobbit",
        collectorNumber = number,
    )

    private fun hobApi(cards: List<ScryfallCard>): ScryfallApi = object : ScryfallApi {
        override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard =
            cards.firstOrNull { it.set == set && it.collectorNumber == number } ?: throw notFound()

        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard =
            error("unused")

        override suspend fun cardById(id: String): ScryfallCard = error("unused")

        override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse {
            if (query.contains("!\"Mirkwood\"")) {
                return ScryfallSearchResponse(cards.filter { it.name == "Mirkwood" })
            }
            if (query.contains("name:/mirkw/")) return ScryfallSearchResponse(cards)
            throw notFound()
        }

        override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = throw notFound()
        override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = throw notFound()
    }

    private fun emptyTcgdex(): TcgdexApi = object : TcgdexApi {
        override suspend fun search(lang: String, name: String?, localId: String?): List<TcgdexCardBrief> =
            emptyList()

        override suspend fun card(lang: String, id: String): TcgdexCard = error("unused")
    }

    private fun unusedScryfall(): ScryfallApi = object : ScryfallApi {
        override suspend fun cardBySetAndNumber(set: String, number: String): ScryfallCard = error("unused")
        override suspend fun cardBySetNumberLang(set: String, number: String, lang: String): ScryfallCard =
            error("unused")
        override suspend fun cardById(id: String): ScryfallCard = error("unused")
        override suspend fun search(query: String, unique: String, page: Int): ScryfallSearchResponse = error("unused")
        override suspend fun namedFuzzy(fuzzy: String): ScryfallCard = error("unused")

        override suspend fun namedFuzzyInSet(fuzzy: String, set: String): ScryfallCard = error("unused")
    }

    private fun notFound(): HttpException {
        val body = "no".toResponseBody("text/plain".toMediaType())
        return HttpException(Response.error<String>(404, body))
    }
}
