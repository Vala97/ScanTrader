package com.scantrader.app

import com.google.gson.JsonParser
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.export.BackupCard
import com.scantrader.app.data.export.BackupCollection
import com.scantrader.app.data.export.CollectionBackup
import com.scantrader.app.data.model.Game
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CollectionBackupTest {
    @Test
    fun roundTripPreservesOptionalNulls() {
        val entities = listOf(
            CollectionEntity(id = 1, name = "Inventario", createdAt = 10L),
            CollectionEntity(id = 2, name = "Binder", createdAt = 20L),
        )
        val cards = mapOf(
            1L to listOf(
                CardEntryEntity(
                    id = 11,
                    collectionId = 1,
                    game = Game.MTG,
                    name = "Lightning Bolt",
                    setCode = "lea",
                    setName = "Limited Edition Alpha",
                    collectorNumber = "161",
                    scryfallId = "abc",
                    tcgplayerId = null,
                    imageUrl = "https://example/img",
                    quantity = 2,
                    language = "English",
                    condition = "Near Mint",
                    foil = false,
                    priceEur = "1.50",
                    priceEurFoil = null,
                    catalogName = "Lightning Bolt",
                    catalogScryfallId = "abc",
                    variant = "frame:showcase",
                    manualPriceEur = "3.00",
                    copyKey = "x",
                ),
            ),
            2L to listOf(
                CardEntryEntity(
                    id = 22,
                    collectionId = 2,
                    game = Game.POKEMON,
                    name = "Pikachu",
                    setCode = "base1",
                    setName = "Base",
                    collectorNumber = "58",
                    scryfallId = null,
                    tcgplayerId = "123",
                    imageUrl = null,
                    quantity = 1,
                    language = "Italian",
                    condition = "Slightly Played",
                    foil = false,
                    tcgdexId = "base1-58",
                    copyKey = "y",
                ),
            ),
        )
        val backup = CollectionBackup.fromEntities(entities, cards, now = 99L)
        val parsed = CollectionBackup.parse(CollectionBackup.toJson(backup))
        assertEquals(1, parsed.version)
        assertEquals(99L, parsed.exportedAt)
        assertEquals(2, parsed.collections.size)
        assertEquals("Inventario", parsed.collections[0].name)
        assertEquals("Lightning Bolt", parsed.collections[0].cards[0].name)
        assertEquals("frame:showcase", parsed.collections[0].cards[0].variant)
        assertEquals("3.00", parsed.collections[0].cards[0].manualPriceEur)
        assertNull(parsed.collections[0].cards[0].tcgplayerId)
        assertEquals("Pikachu", parsed.collections[1].cards[0].name)
        assertEquals("base1-58", parsed.collections[1].cards[0].tcgdexId)
        val restored = parsed.collections[0].cards[0].toEntity(collectionId = 7)
        assertEquals(7L, restored.collectionId)
        assertEquals(0L, restored.id)
        assertTrue(restored.copyKey.isNotBlank())
    }

    @Test
    fun exportJsonUsesCanonicalFieldNames() {
        val entities = listOf(
            CollectionEntity(id = 1, name = "Inventario", createdAt = 10L),
        )
        val cards = mapOf(
            1L to listOf(
                CardEntryEntity(
                    id = 11,
                    collectionId = 1,
                    game = Game.MTG,
                    name = "Lightning Bolt",
                    setCode = "lea",
                    setName = "Limited Edition Alpha",
                    collectorNumber = "161",
                    scryfallId = "abc",
                    tcgplayerId = null,
                    imageUrl = "https://example/img",
                    quantity = 2,
                    language = "English",
                    condition = "Near Mint",
                    foil = false,
                    priceEur = "1.50",
                    priceEurFoil = null,
                    catalogName = "Lightning Bolt",
                    catalogScryfallId = "abc",
                    variant = "frame:showcase",
                    manualPriceEur = "3.00",
                    copyKey = "x",
                ),
            ),
        )
        val backup = CollectionBackup.fromEntities(entities, cards, now = 99L)
        val json = CollectionBackup.toJson(backup)
        val obj = JsonParser.parseString(json).asJsonObject
        assertEquals(setOf("version", "exportedAt", "collections"), obj.keySet())
        assertEquals(CollectionBackup.VERSION, obj.get("version").asInt)
        assertEquals(99L, obj.get("exportedAt").asLong)
        val collection = obj.getAsJsonArray("collections")[0].asJsonObject
        assertEquals(setOf("name", "createdAt", "cards"), collection.keySet())
        val card = collection.getAsJsonArray("cards")[0].asJsonObject
        assertEquals(
            setOf(
                "game",
                "name",
                "setCode",
                "setName",
                "collectorNumber",
                "scryfallId",
                "tcgplayerId",
                "imageUrl",
                "quantity",
                "language",
                "condition",
                "foil",
                "priceEur",
                "priceEurFoil",
                "priceUsd",
                "priceUsdFoil",
                "priceCurrency",
                "priceSource",
                "catalogName",
                "catalogScryfallId",
                "createdAt",
                "variant",
                "tcgdexId",
                "manualPriceEur",
            ),
            card.keySet(),
        )
        assertEquals("MTG", card.get("game").asString)
        val parsed = CollectionBackup.parse(json)
        assertEquals(backup, parsed)
    }

    @Test
    fun parseFullJsonFixture() {
        val parsed = CollectionBackup.parse(FULL_FIXTURE)
        assertEquals(1, parsed.version)
        assertEquals(1_700_000_000_000L, parsed.exportedAt)
        assertEquals(2, parsed.collections.size)
        val inventario = parsed.collections[0]
        assertEquals("Inventario", inventario.name)
        assertEquals(11L, inventario.createdAt)
        assertEquals(2, inventario.cards.size)
        val bolt = inventario.cards[0]
        assertEquals(Game.MTG, bolt.game)
        assertEquals("Lightning Bolt", bolt.name)
        assertEquals("lea", bolt.setCode)
        assertEquals("161", bolt.collectorNumber)
        assertEquals("abc", bolt.scryfallId)
        assertEquals("https://example/img", bolt.imageUrl)
        assertEquals(2, bolt.quantity)
        assertEquals("English", bolt.language)
        assertEquals("Near Mint", bolt.condition)
        assertEquals(false, bolt.foil)
        assertEquals("1.50", bolt.priceEur)
        assertNull(bolt.priceEurFoil)
        assertEquals("Lightning Bolt", bolt.catalogName)
        assertEquals("abc", bolt.catalogScryfallId)
        assertEquals("frame:showcase", bolt.variant)
        assertEquals("3.00", bolt.manualPriceEur)
        val foil = inventario.cards[1]
        assertEquals("Brainstorm", foil.name)
        assertEquals(true, foil.foil)
        assertEquals("2.00", foil.priceEurFoil)
        val pokemon = parsed.collections[1]
        assertEquals("Binder", pokemon.name)
        assertEquals(1, pokemon.cards.size)
        assertEquals(Game.POKEMON, pokemon.cards[0].game)
        assertEquals("Pikachu", pokemon.cards[0].name)
        assertEquals("base1-58", pokemon.cards[0].tcgdexId)
        assertEquals("Italian", pokemon.cards[0].language)
    }

    @Test
    fun uniqueImportNameAvoidsCollisions() {
        assertEquals("Binder", CollectionBackup.uniqueImportName("Binder", emptySet()))
        assertEquals("Binder (import)", CollectionBackup.uniqueImportName("Binder", setOf("Binder")))
        assertEquals(
            "Binder (import 2)",
            CollectionBackup.uniqueImportName("Binder", setOf("Binder", "Binder (import)")),
        )
        assertEquals(
            "binder (import)",
            CollectionBackup.uniqueImportName("binder", setOf("BINDER")),
        )
    }

    @Test
    fun rejectsInvalidJsonAndWrongVersion() {
        assertFailsWith(CollectionBackup.INVALID_JSON) { CollectionBackup.parse("{not json") }
        assertFailsWith(CollectionBackup.unsupportedVersionMessage(2)) {
            CollectionBackup.parse("""{"version":2,"exportedAt":1,"collections":[]}""")
        }
        assertFailsWith(CollectionBackup.EMPTY_JSON) { CollectionBackup.parse("   ") }
        assertFailsWith(CollectionBackup.EMPTY_JSON) { CollectionBackup.parse("null") }
        assertFailsWith(CollectionBackup.INVALID_JSON) { CollectionBackup.parse("[]") }
        assertFailsWith(CollectionBackup.MISSING_VERSION) {
            CollectionBackup.parse("""{"exportedAt":1,"collections":[]}""")
        }
        assertFailsWith(CollectionBackup.MISSING_VERSION) {
            CollectionBackup.parse("""{"version":"uno","collections":[]}""")
        }
        // Official 0.4–0.6 (and the Pixel VC16 build) wrote obfuscated keys
        // and omitted version. No legacy adapter: those files stay rejected.
        assertFailsWith(CollectionBackup.MISSING_VERSION) {
            CollectionBackup.parse("""{"a":99,"b":[]}""")
        }
    }

    @Test
    fun rejectsWrongStructureWithoutCrashing() {
        assertFailsWith(CollectionBackup.MISSING_COLLECTIONS) {
            CollectionBackup.parse("""{"version":1,"exportedAt":1}""")
        }
        assertFailsWith(CollectionBackup.MISSING_COLLECTIONS) {
            CollectionBackup.parse("""{"version":1,"collections":{"name":"Inventario"}}""")
        }
        assertFailsWith(CollectionBackup.INVALID_COLLECTION) {
            CollectionBackup.parse("""{"version":1,"collections":["Inventario"]}""")
        }
        assertFailsWith(CollectionBackup.INVALID_COLLECTION) {
            CollectionBackup.parse("""{"version":1,"collections":[null]}""")
        }
        assertFailsWith(CollectionBackup.INVALID_COLLECTION) {
            CollectionBackup.parse("""{"version":1,"collections":[{"name":"A","cards":"nope"}]}""")
        }
        assertFailsWith(CollectionBackup.INVALID_CARD) {
            CollectionBackup.parse("""{"version":1,"collections":[{"name":"A","cards":[1]}]}""")
        }
        assertFailsWith(CollectionBackup.INVALID_CARD) {
            CollectionBackup.parse("""{"version":1,"collections":[{"cards":[{"name":"Bolt"}, true]}]}""")
        }
    }

    @Test
    fun importUserMessageHidesSqliteText() {
        assertEquals(
            CollectionBackup.IMPORT_FAILED,
            CollectionBackup.importUserMessage(
                RuntimeException("UNIQUE constraint failed: card_entries.collectionId, card_entries.copyKey"),
            ),
        )
        assertEquals(
            CollectionBackup.IMPORT_FAILED,
            CollectionBackup.importUserMessage(RuntimeException("SQLITE_CONSTRAINT")),
        )
        assertEquals(
            CollectionBackup.INVALID_JSON,
            CollectionBackup.importUserMessage(IllegalArgumentException(CollectionBackup.INVALID_JSON)),
        )
        assertEquals(
            CollectionBackup.IMPORT_FAILED,
            CollectionBackup.importUserMessage(RuntimeException()),
        )
    }

    @Test
    fun backupCardDropsIds() {
        val card = BackupCard.from(
            CardEntryEntity(
                id = 99,
                collectionId = 5,
                game = Game.MTG,
                name = "Bolt",
                setCode = "m21",
                setName = "Core",
                collectorNumber = "1",
                scryfallId = null,
                tcgplayerId = null,
                imageUrl = null,
                quantity = 1,
                language = "English",
                condition = "Near Mint",
                foil = true,
            ),
        )
        val json = CollectionBackup.toJson(
            CollectionBackup(
                collections = listOf(BackupCollection(name = "A", createdAt = 1L, cards = listOf(card))),
            ),
        )
        assertTrue(!json.contains("\"id\""))
        assertTrue(!json.contains("collectionId"))
    }

    private fun assertFailsWith(message: String, block: () -> Unit) {
        try {
            block()
            fail("expected: $message")
        } catch (e: IllegalArgumentException) {
            assertEquals(message, e.message)
        } catch (e: ClassCastException) {
            fail("structure errors must not throw ClassCastException: ${e.message}")
        }
    }

    companion object {
        const val FULL_FIXTURE = """
        {
          "version": 1,
          "exportedAt": 1700000000000,
          "collections": [
            {
              "name": "Inventario",
              "createdAt": 11,
              "cards": [
                {
                  "game": "MTG",
                  "name": "Lightning Bolt",
                  "setCode": "lea",
                  "setName": "Limited Edition Alpha",
                  "collectorNumber": "161",
                  "scryfallId": "abc",
                  "tcgplayerId": null,
                  "imageUrl": "https://example/img",
                  "quantity": 2,
                  "language": "English",
                  "condition": "Near Mint",
                  "foil": false,
                  "priceEur": "1.50",
                  "priceEurFoil": null,
                  "priceUsd": null,
                  "priceUsdFoil": null,
                  "priceCurrency": "EUR",
                  "priceSource": "CardTrader",
                  "catalogName": "Lightning Bolt",
                  "catalogScryfallId": "abc",
                  "createdAt": 21,
                  "variant": "frame:showcase",
                  "tcgdexId": null,
                  "manualPriceEur": "3.00"
                },
                {
                  "game": "MTG",
                  "name": "Brainstorm",
                  "setCode": "ice",
                  "setName": "Ice Age",
                  "collectorNumber": "61",
                  "scryfallId": "bs",
                  "imageUrl": null,
                  "quantity": 1,
                  "language": "English",
                  "condition": "Near Mint",
                  "foil": true,
                  "priceEur": "1.00",
                  "priceEurFoil": "2.00",
                  "catalogName": "Brainstorm",
                  "createdAt": 22
                }
              ]
            },
            {
              "name": "Binder",
              "createdAt": 12,
              "cards": [
                {
                  "game": "POKEMON",
                  "name": "Pikachu",
                  "setCode": "base1",
                  "setName": "Base",
                  "collectorNumber": "58",
                  "scryfallId": null,
                  "tcgplayerId": "123",
                  "imageUrl": null,
                  "quantity": 1,
                  "language": "Italian",
                  "condition": "Slightly Played",
                  "foil": false,
                  "tcgdexId": "base1-58",
                  "createdAt": 23
                }
              ]
            }
          ]
        }
        """
    }
}
