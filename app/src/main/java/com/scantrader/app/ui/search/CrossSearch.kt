package com.scantrader.app.ui.search

import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.FriendCardRow
import com.scantrader.app.data.db.PersonalCardRow
import com.scantrader.app.ui.collection.foldMatch

/** Results shown at most: the list stays fast on a big collection. */
const val CROSS_SEARCH_LIMIT = 300

/**
 * Search across collections. Every word must match the name (printed or
 * English), the expansion name or code, or the collector number.
 * A number word matches the collector number without leading zeros
 * (`61` finds `061`), so «bolt 161» finds Lightning Bolt #161.
 */
fun crossSearchMatches(card: CardEntryEntity, query: String): Boolean {
    val words = foldMatch(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return false
    val name = foldMatch(card.name)
    val english = foldMatch(card.catalogName.orEmpty())
    val setName = foldMatch(card.setName)
    val setCode = foldMatch(card.setCode.trim())
    val number = normalizeNumber(card.collectorNumber)
    return words.all { word ->
        name.contains(word) ||
            english.contains(word) ||
            setName.contains(word) ||
            setCode == word ||
            (word.length >= 3 && setCode.contains(word)) ||
            (number.isNotEmpty() && number == normalizeNumber(word))
    }
}

internal fun normalizeNumber(raw: String): String {
    val lower = foldMatch(raw.trim()).substringBefore('/').trim()
    val digits = lower.takeWhile { it.isDigit() }
    if (digits.isEmpty()) return lower
    return (digits.trimStart('0').ifEmpty { "0" }) + lower.drop(digits.length)
}

private fun resultOrder(): Comparator<CardEntryEntity> =
    compareBy<CardEntryEntity> { foldMatch(it.name) }
        .thenBy { foldMatch(it.setName) }
        .thenBy { normalizeNumber(it.collectorNumber) }

fun searchPersonal(rows: List<PersonalCardRow>, query: String): List<PersonalCardRow> =
    rows.asSequence()
        .filter { crossSearchMatches(it.card, query) }
        .sortedWith(compareBy(resultOrder()) { r: PersonalCardRow -> r.card }.thenBy { foldMatch(it.collectionName) })
        .take(CROSS_SEARCH_LIMIT)
        .toList()

fun interestKey(sharerId: String, copyKey: String): String = "$sharerId\u001f$copyKey"

/**
 * «Chi ha questa carta?»: friends' cards for [query]. With [onlyInterests]
 * an empty query lists every card marked «Mi interessa».
 */
fun searchFriends(
    rows: List<FriendCardRow>,
    query: String,
    interests: Set<String>,
    onlyInterests: Boolean,
): List<FriendCardRow> {
    val blank = query.isBlank()
    if (blank && !onlyInterests) return emptyList()
    return rows.asSequence()
        .filter { !onlyInterests || interestKey(it.ownerId, it.card.copyKey) in interests }
        .filter { blank || crossSearchMatches(it.card, query) }
        .sortedWith(compareBy(resultOrder()) { r: FriendCardRow -> r.card }.thenBy { foldMatch(it.ownerName) })
        .take(CROSS_SEARCH_LIMIT)
        .toList()
}
