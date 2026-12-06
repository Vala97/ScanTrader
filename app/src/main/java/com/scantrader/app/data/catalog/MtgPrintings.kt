package com.scantrader.app.data.catalog

import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.network.scryfall.ScryfallCard
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.scan.CardFinish
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * Every paper printing of an exact Magic name, across all sets.
 * Recognition / [CatalogLookup.identify] is unchanged; this is only for the confirm list.
 */
object MtgPrintings {
    /** Scryfall returns 175 cards per page. Eight pages is a hard cap for huge reprints. */
    const val MAX_PAGES = 8

    data class UserQuery(val name: String, val collectorNumber: String?)

    fun sanitize(name: String): String = name.replace("\"", "").trim()

    fun exactQuery(name: String): String {
        val safe = sanitize(name)
        return "!\"$safe\" game:paper"
    }

    /**
     * `"Lightning Bolt 161"` → name + collector. A trailing token that looks like
     * a collector number (`161`, `161a`, `64`) is split off; otherwise the whole
     * string is the name.
     */
    fun parseUserQuery(raw: String): UserQuery? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val match = Regex("""^(.*\S)\s+(\d+[a-zA-Z]?)$""").matchEntire(trimmed)
        return if (match != null) {
            UserQuery(match.groupValues[1].trim(), match.groupValues[2])
        } else {
            UserQuery(trimmed, null)
        }
    }

    fun collectorMatches(cardNumber: String?, wanted: String): Boolean {
        val raw = cardNumber?.trim().orEmpty()
        val want = wanted.trim()
        if (raw.isEmpty() || want.isEmpty()) return false
        if (raw.equals(want, ignoreCase = true)) return true
        return normalizeCollector(raw) == normalizeCollector(want)
    }

    /** Current match first, then the rest by `released_at` ascending (oldest first). */
    fun arrange(prints: List<IdentifiedCard>, current: IdentifiedCard?): List<IdentifiedCard> {
        val unique = prints.distinctBy { it.identityKey() }
        val sorted = unique.sortedWith(
            compareBy<IdentifiedCard> { it.releasedAt.isNullOrBlank() }
                .thenBy { it.releasedAt.orEmpty() }
                .thenBy { it.setCode.lowercase(Locale.ROOT) }
                .thenBy { normalizeCollector(it.collectorNumber) },
        )
        if (current == null) return sorted
        val enriched = current.copy(
            releasedAt = current.releasedAt ?: sorted.firstOrNull { samePrint(it, current) }?.releasedAt,
        )
        val rest = sorted.filterNot { samePrint(it, enriched) }
        return listOf(enriched) + rest
    }

    fun samePrint(a: IdentifiedCard, b: IdentifiedCard): Boolean {
        val ids = listOfNotNull(a.scryfallId, a.catalogScryfallId)
        val other = listOfNotNull(b.scryfallId, b.catalogScryfallId)
        if (ids.any { it in other }) return true
        if (!a.setCode.equals(b.setCode, ignoreCase = true)) return false
        return collectorMatches(a.collectorNumber, b.collectorNumber)
    }

    /**
     * Exact-name paper prints. When [collectorNumber] is set, only that number is
     * kept; if none match, the unfiltered name list is returned.
     */
    suspend fun load(
        scryfall: ScryfallClient,
        name: String,
        current: IdentifiedCard? = null,
        collectorNumber: String? = null,
    ): List<IdentifiedCard> {
        val fetched = fetchExact(scryfall, name)
        val identified = if (!collectorNumber.isNullOrBlank()) {
            val filtered = fetched.filter { collectorMatches(it.collectorNumber, collectorNumber) }
            if (filtered.isNotEmpty()) filtered else fetched
        } else {
            fetched
        }
        return arrange(identified, current)
    }

    /**
     * Manual "Cerca nel catalogo" for Magic: exact name (all sets, year asc);
     * name + number filters then falls back; an inexact name is resolved with
     * Scryfall fuzzy/named and then expanded to every paper print.
     */
    suspend fun searchUserQuery(
        scryfall: ScryfallClient,
        raw: String,
        current: IdentifiedCard? = null,
    ): List<IdentifiedCard> {
        val query = parseUserQuery(raw) ?: return emptyList()
        val exact = fetchExact(scryfall, query.name)
        if (exact.isNotEmpty()) {
            val filtered = applyCollectorOrFallback(exact, query.collectorNumber)
            return arrange(filtered, current.takeIf { it != null && sameOracle(it, query.name, exact) })
        }
        // 404 is "no such card"; a timeout, a dropped connection or a 429 is not,
        // and reaches the screen as "Scryfall non risponde".
        val fuzzy = try {
            scryfall.namedFuzzy(query.name)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (CatalogFailures.isMiss(t)) null else throw CatalogFailures.asUnavailable(t)
        } ?: return emptyList()
        // The fuzzy card is already a good answer: keep it if the print list cannot load.
        val resolved = try {
            fetchExact(scryfall, fuzzy.name)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (CatalogFailures.isUnavailable(t)) emptyList() else throw t
        }
        if (resolved.isEmpty()) {
            return arrange(listOf(fuzzy.toIdentifiedCard()), current = null)
        }
        return arrange(applyCollectorOrFallback(resolved, query.collectorNumber), current = null)
    }

    private suspend fun fetchExact(scryfall: ScryfallClient, name: String): List<IdentifiedCard> {
        val safe = sanitize(name)
        if (safe.isBlank()) return emptyList()
        val cards = try {
            scryfall.searchAllPages(exactQuery(safe), maxPages = MAX_PAGES)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (CatalogFailures.isMiss(t)) emptyList() else throw CatalogFailures.asUnavailable(t)
        }
        return cards.map { it.toIdentifiedCard() }
    }

    private fun applyCollectorOrFallback(
        prints: List<IdentifiedCard>,
        collectorNumber: String?,
    ): List<IdentifiedCard> {
        if (collectorNumber.isNullOrBlank()) return prints
        val filtered = prints.filter { collectorMatches(it.collectorNumber, collectorNumber) }
        return filtered.ifEmpty { prints }
    }

    private fun sameOracle(current: IdentifiedCard, queryName: String, prints: List<IdentifiedCard>): Boolean {
        val q = sanitize(queryName)
        if (q.isBlank()) return false
        if (sanitize(current.catalogName ?: "").equals(q, ignoreCase = true)) return true
        if (sanitize(current.name).equals(q, ignoreCase = true)) return true
        return prints.any { samePrint(it, current) }
    }

    private fun normalizeCollector(raw: String): String {
        val trimmed = raw.trim()
        val match = Regex("""^(0*)(\d+)(.*)$""").find(trimmed) ?: return trimmed.lowercase(Locale.ROOT)
        val number = match.groupValues[2].trimStart('0').ifEmpty { "0" }
        return number + match.groupValues[3].lowercase(Locale.ROOT)
    }
}

/** Mapping used by the confirm print list. Does not hit the network. */
fun ScryfallCard.toIdentifiedCard(ocrScore: Float? = null): IdentifiedCard =
    IdentifiedCard(
        game = Game.MTG,
        name = localizedPrintedName() ?: name,
        catalogName = name.takeIf { it.isNotBlank() },
        setCode = set,
        setName = setName.orEmpty(),
        collectorNumber = collectorNumber,
        scryfallId = id,
        tcgplayerId = tcgplayerId?.toString(),
        imageUrl = bestImageUrl(),
        priceEur = prices?.eur?.takeIf { it.isNotBlank() },
        priceEurFoil = prices?.eurFoil?.takeIf { it.isNotBlank() },
        priceUsd = prices?.usd?.takeIf { it.isNotBlank() },
        priceUsdFoil = prices?.usdFoil?.takeIf { it.isNotBlank() },
        priceCurrency = if (
            !prices?.eur.isNullOrBlank() || !prices?.eurFoil.isNullOrBlank()
        ) {
            "EUR"
        } else {
            null
        },
        priceSource = if (
            !prices?.eur.isNullOrBlank() || !prices?.eurFoil.isNullOrBlank()
        ) {
            "Scryfall"
        } else {
            null
        },
        printedName = printedName?.takeIf { it.isNotBlank() },
        catalogLang = lang?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() },
        finish = CardFinish.from(finishes, frameEffects, promoTypes),
        ocrScore = ocrScore,
        releasedAt = releasedAt?.takeIf { it.isNotBlank() },
    )
