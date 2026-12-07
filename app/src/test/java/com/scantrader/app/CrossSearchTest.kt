package com.scantrader.app

import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.FriendCardRow
import com.scantrader.app.data.db.PersonalCardRow
import com.scantrader.app.data.db.stamped
import com.scantrader.app.data.model.Game
import com.scantrader.app.ui.search.crossSearchMatches
import com.scantrader.app.ui.search.interestKey
import com.scantrader.app.ui.search.searchFriends
import com.scantrader.app.ui.search.searchPersonal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossSearchTest {
    private fun card(
        name: String,
        setCode: String = "lea",
        setName: String = "Alpha",
        number: String = "161",
        collectionId: Long = 1,
        catalogName: String? = null,
    ) = CardEntryEntity(
        collectionId = collectionId,
        game = Game.MTG,
        name = name,
        setCode = setCode,
        setName = setName,
        collectorNumber = number,
        scryfallId = "$setCode-$number",
        tcgplayerId = null,
        imageUrl = null,
        quantity = 1,
        language = "English",
        condition = "Near Mint",
        foil = false,
        catalogName = catalogName,
    ).stamped()

    @Test
    fun matchesNameSetAndNumber() {
        val bolt = card("Lightning Bolt")
        assertTrue(crossSearchMatches(bolt, "bolt"))
        assertTrue(crossSearchMatches(bolt, "LIGHTNING bolt"))
        assertTrue(crossSearchMatches(bolt, "alpha"))
        assertTrue(crossSearchMatches(bolt, "lea"))
        assertTrue(crossSearchMatches(bolt, "bolt 161"))
        assertFalse(crossSearchMatches(bolt, "bolt 162"))
        assertFalse(crossSearchMatches(bolt, "  "))
    }

    @Test
    fun numberIgnoresLeadingZerosAndTotal() {
        val pika = card("Pikachu", setCode = "sv3pt5", setName = "151", number = "025/165")
        assertTrue(crossSearchMatches(pika, "25"))
        assertTrue(crossSearchMatches(pika, "025"))
        assertFalse(crossSearchMatches(pika, "165"))
    }

    @Test
    fun matchesEnglishNameAndAccents() {
        val fulmine = card("Fulmine Ç", catalogName = "Lightning Bolt")
        assertTrue(crossSearchMatches(fulmine, "lightning"))
        assertTrue(crossSearchMatches(fulmine, "fulmine"))
    }

    @Test
    fun shortSetCodeNeedsExactMatch() {
        val c = card("Opt", setCode = "xln")
        assertTrue(crossSearchMatches(c, "xln"))
        assertFalse(crossSearchMatches(c, "xl"))
    }

    @Test
    fun personalResultsAreSorted() {
        val rows = listOf(
            PersonalCardRow(card("Lightning Bolt", collectionId = 2), "Trade"),
            PersonalCardRow(card("Counterspell"), "Inventario"),
            PersonalCardRow(card("Lightning Bolt", collectionId = 1), "Binder"),
        )
        val result = searchPersonal(rows, "bolt")
        assertEquals(listOf("Binder", "Trade"), result.map { it.collectionName })
    }

    @Test
    fun friendsSearchAndInterestFilter() {
        val bolt = card("Lightning Bolt")
        val opt = card("Opt", setCode = "xln", number = "65")
        val rows = listOf(
            FriendCardRow(bolt, "a", "Marco", 1L),
            FriendCardRow(bolt, "b", "Luca", 1L),
            FriendCardRow(opt, "a", "Marco", 1L),
        )
        assertTrue(searchFriends(rows, "", emptySet(), onlyInterests = false).isEmpty())
        assertEquals(listOf("Luca", "Marco"), searchFriends(rows, "bolt", emptySet(), false).map { it.ownerName })
        val marked = setOf(interestKey("a", opt.copyKey))
        assertEquals(listOf("Opt"), searchFriends(rows, "", marked, onlyInterests = true).map { it.card.name })
        assertTrue(searchFriends(rows, "bolt", marked, onlyInterests = true).isEmpty())
    }
}
