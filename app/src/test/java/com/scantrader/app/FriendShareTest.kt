package com.scantrader.app

import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.export.CollectionBackup
import com.scantrader.app.data.export.FriendShare
import com.scantrader.app.data.model.Game
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FriendShareTest {
    private fun entry(collectionId: Long, manual: String? = "9.99") = CardEntryEntity(
        collectionId = collectionId,
        game = Game.MTG,
        name = "Lightning Bolt",
        setCode = "lea",
        setName = "Alpha",
        collectorNumber = "161",
        scryfallId = "lea-161",
        tcgplayerId = null,
        imageUrl = null,
        quantity = 2,
        language = "English",
        condition = "Near Mint",
        foil = false,
        priceEur = "450.00",
        priceCurrency = "EUR",
        priceSource = "Cardmarket",
        manualPriceEur = manual,
    )

    private fun sample(): FriendShare = FriendShare.build(
        sharerId = "11111111-2222-3333-4444-555555555555",
        sharerName = "  Marco ",
        collections = listOf(CollectionEntity(id = 1, name = "Binder", createdAt = 5L)),
        cardsByCollection = mapOf(1L to listOf(entry(1))),
        now = 42L,
    )

    @Test
    fun roundTripKeepsMarketPricesAndDropsManualPrice() {
        val json = FriendShare.toJson(sample())
        assertTrue(json.contains("\"kind\":\"share\""))
        assertTrue(json.contains("\"version\":2"))
        assertTrue(!json.contains("9.99"))
        val parsed = FriendShare.parse(json)
        assertEquals("Marco", parsed.sharerName)
        assertEquals(42L, parsed.exportedAt)
        assertEquals(2, parsed.copies)
        val card = parsed.collections.single().cards.single()
        assertEquals("450.00", card.priceEur)
        assertNull(card.manualPriceEur)
    }

    @Test
    fun parseStripsManualPriceWrittenByHand() {
        val json = FriendShare.toJson(sample()).replace("\"manualPriceEur\":null", "\"manualPriceEur\":\"7.00\"")
        assertTrue(json.contains("7.00"))
        assertNull(FriendShare.parse(json).collections.single().cards.single().manualPriceEur)
    }

    @Test
    fun backupImportRefusesShareFile() {
        expect(CollectionBackup.SHARE_FILE) { CollectionBackup.parse(FriendShare.toJson(sample())) }
    }

    @Test
    fun shareImportRefusesBackup() {
        val backup = CollectionBackup.toJson(
            CollectionBackup.fromEntities(
                listOf(CollectionEntity(id = 1, name = "Binder")),
                mapOf(1L to listOf(entry(1))),
            ),
        )
        expect(FriendShare.IS_BACKUP) { FriendShare.parse(backup) }
    }

    @Test
    fun refusesBrokenFiles() {
        expect(FriendShare.EMPTY) { FriendShare.parse("  ") }
        expect(FriendShare.INVALID) { FriendShare.parse("[1,2]") }
        expect(FriendShare.INVALID) { FriendShare.parse("{nope") }
        val json = FriendShare.toJson(sample())
        expect(FriendShare.UNSUPPORTED) { FriendShare.parse(json.replace("\"version\":2", "\"version\":3")) }
        expect(FriendShare.MISSING_SHARER) {
            FriendShare.parse(json.replace("11111111-2222-3333-4444-555555555555", " "))
        }
        val empty = FriendShare.build("id-1", "Marco", listOf(CollectionEntity(id = 1, name = "Vuota")), emptyMap())
        expect(FriendShare.NO_CARDS) { FriendShare.parse(FriendShare.toJson(empty)) }
    }

    @Test
    fun fileNameIsSafe() {
        val name = FriendShare.fileName("Marco Rossi / Siena")
        assertTrue(name, name.startsWith("scantrader-collezione-"))
        assertTrue(name, name.endsWith(".json"))
        assertTrue(name, name.none { it == '/' || it == ' ' })
    }

    private fun expect(message: String, block: () -> Unit) {
        try {
            block()
            fail("expected: $message")
        } catch (e: IllegalArgumentException) {
            assertEquals(message, e.message)
        }
    }
}
