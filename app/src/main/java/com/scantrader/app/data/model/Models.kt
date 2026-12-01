package com.scantrader.app.data.model

enum class Game(val csvLabel: String, val shareLabel: String, val scannable: Boolean = true, val foilChoice: Boolean = true) {
    MTG("mtg", "Magic"),
    POKEMON("pokemon", "Pokémon", foilChoice = false),
    RIFTBOUND("riftbound", "Riftbound"),
    // Catalogo CardTrader per espansione (CtGameCatalog); su CardTrader non hanno l'opzione foil
    ONE_PIECE("onepiece", "One Piece", foilChoice = false),
    DRAGON_BALL("dragonball", "Dragon Ball Super", foilChoice = false),
    YUGIOH("yugioh", "Yu-Gi-Oh!", foilChoice = false),
    UNION_ARENA("unionarena", "Union Arena", foilChoice = false),
    // Solo inventario (collezione "Cardtrader" allineata dal DLS Tracker)
    OTHER("other", "Altri giochi", scannable = false, foilChoice = false),
    ;

    companion object {
        /** Nome del gioco su Cardtrader -> gioco dell'app. */
        fun fromCardTrader(name: String): Game {
            val n = name.lowercase().replace(Regex("[^a-z]"), "")
            return when {
                n.contains("riftbound") -> RIFTBOUND
                n.contains("magic") -> MTG
                n.contains("pok") -> POKEMON
                n.contains("onepiece") -> ONE_PIECE
                n.contains("dragonball") -> DRAGON_BALL
                n.contains("yugioh") -> YUGIOH
                n.contains("unionarena") -> UNION_ARENA
                else -> OTHER
            }
        }
    }
}

enum class CardCondition(val csvValue: String, val label: String) {
    NEAR_MINT("Near Mint", "Near Mint"),
    SLIGHTLY_PLAYED("Slightly Played", "Slightly Played"),
    MODERATELY_PLAYED("Moderately Played", "Moderately Played"),
    HEAVILY_PLAYED("Heavily Played", "Heavily Played"),
    DAMAGED("Damaged", "Damaged"),
}

enum class CardLanguage(val csvValue: String, val label: String) {
    ENGLISH("English", "English"),
    ITALIAN("Italian", "Italiano"),
    FRENCH("French", "Français"),
    GERMAN("German", "Deutsch"),
    SPANISH("Spanish", "Español"),
    PORTUGUESE("Portuguese", "Português"),
    JAPANESE("Japanese", "日本語"),
    KOREAN("Korean", "한국어"),
    CHINESE_S("Chinese", "简体中文"),
    CHINESE_T("Chinese Traditional", "繁體中文"),
    ;

    /** Abbreviazione UI inventario (`ITA`, `ENG`, …). */
    fun abbr(): String = when (this) {
        ENGLISH -> "ENG"
        ITALIAN -> "ITA"
        FRENCH -> "FRA"
        GERMAN -> "GER"
        SPANISH -> "SPA"
        PORTUGUESE -> "POR"
        JAPANESE -> "JAP"
        KOREAN -> "KOR"
        CHINESE_S -> "CHS"
        CHINESE_T -> "CHT"
    }

    /** Scryfall language code (`it`, `zhs`, …). */
    fun scryfallLang(): String = when (this) {
        ENGLISH -> "en"
        ITALIAN -> "it"
        FRENCH -> "fr"
        GERMAN -> "de"
        SPANISH -> "es"
        PORTUGUESE -> "pt"
        JAPANESE -> "ja"
        KOREAN -> "ko"
        CHINESE_S -> "zhs"
        CHINESE_T -> "zht"
    }

    /** CardTrader `mtg_language` (`jp`, `zh-CN`, …). */
    fun cardTraderLang(): String = when (this) {
        JAPANESE -> "jp"
        KOREAN -> "kr"
        CHINESE_S -> "zh-CN"
        CHINESE_T -> "zh-TW"
        else -> scryfallLang()
    }

    companion object {
        fun fromCatalogCode(code: String): CardLanguage? = when (code.trim().lowercase()) {
            "en", "english" -> ENGLISH
            "it", "italian" -> ITALIAN
            "fr", "french" -> FRENCH
            "de", "german" -> GERMAN
            "es", "spanish" -> SPANISH
            "pt", "portuguese" -> PORTUGUESE
            "ja", "jp", "japanese" -> JAPANESE
            "ko", "kr", "korean" -> KOREAN
            "zhs", "zh", "zh-cn", "zh_cn", "chinese" -> CHINESE_S
            "zht", "zh-tw", "zh_tw", "traditional" -> CHINESE_T
            else -> null
        }

        fun fromCsvValue(raw: String): CardLanguage? =
            entries.firstOrNull { it.csvValue.equals(raw.trim(), ignoreCase = true) }

        /** Abbreviazione da valore DB (`Italian` → `ITA`); stringa grezza se sconosciuta. */
        fun abbrOf(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return fromCsvValue(trimmed)?.abbr()
                ?: fromCatalogCode(trimmed)?.abbr()
                ?: trimmed.take(3).uppercase()
        }
    }
}

data class ParsedCardText(
    val nameGuess: String?,
    val collectorNumber: String?,
    val setCode: String?,
    /** Denominator from Pokémon `124/182` — helps disambiguate the set. */
    val setCardCount: Int? = null,
    /**
     * Language glued to the set code (`ELDIT…` → `it`).
     * Used to verify a set+collector hit against that printing's printed name.
     */
    val printedLang: String? = null,
    /**
     * Magic: language code read next to the set on the collector line
     * (`LCC • IT`, `DMU • ES`, `NEO • JP`). Language detection only; the
     * catalog lookup keeps using [printedLang].
     */
    val collectorLang: String? = null,
)

data class IdentifiedCard(
    val game: Game,
    val name: String,
    val setCode: String,
    val setName: String,
    val collectorNumber: String,
    val scryfallId: String? = null,
    /** TCGdex card id (e.g. `base1-32`, `sv10-072`). */
    val tcgdexId: String? = null,
    val tcgplayerId: String? = null,
    val imageUrl: String? = null,
    /** Cardmarket EUR from Scryfall (non-foil). */
    val priceEur: String? = null,
    /** Cardmarket EUR foil from Scryfall. */
    val priceEurFoil: String? = null,
    val priceUsd: String? = null,
    val priceUsdFoil: String? = null,
    /** `EUR` for the amount shown as the proposed price. */
    val priceCurrency: String? = null,
    /** `CardTrader`, `Scryfall`, `Scryfall (circa)`, or `Cardmarket`. */
    val priceSource: String? = null,
    /** Catalog/OCR prior in 0..1 (set+number strong, name weak). */
    val ocrScore: Float? = null,
    /** On-device art similarity vs scan crop in 0..1. */
    val visualScore: Float? = null,
    /**
     * Neural gallery (Milo) similarity when this card came from the image search,
     * not from the art fingerprint ranker. Magic: gallery + collector decide the card.
     */
    val galleryScore: Float? = null,
    /** Fused confidence used for ranking and auto-scan. */
    val matchConfidence: Float? = null,
    /**
     * Localized title (Scryfall `printed_name`) when [name] is the English oracle name.
     * Autoscan compares OCR against this so an Italian printing is not a name conflict.
     */
    val printedName: String? = null,
    /** Scryfall/TCGdex code of [printedName], when it was resolved (`it`, `ja`, …). */
    val printedLang: String? = null,
    /**
     * Language of this catalog object (`en`, `it`, …). Distinct from [printedLang]:
     * an English printing has no printed title but is still `en`.
     */
    val catalogLang: String? = null,
    /**
     * Finish / variant that is not already the collector number: Scryfall
     * `finishes`, frame effects, and promo types (`nonfoil+foil`, `etched`,
     * `frame:showcase`). Null when the catalog object did not say.
     */
    val finish: String? = null,
    /**
     * English blueprint name for the CardTrader CSV (`Frogtosser Banneret`,
     * `Smitten Swordmaster // Curry Favor`). [name] stays the title shown in the app.
     */
    val catalogName: String? = null,
    /**
     * Scryfall id of the English printing when [scryfallId] is a localized print.
     * Null when [scryfallId] is already the English card CardTrader stores.
     */
    val catalogScryfallId: String? = null,
    /** CardTrader blueprint id (Riftbound catalog comes from CardTrader). */
    val ctBlueprintId: Int? = null,
    /** CardTrader rarity (`Common`, `Showcase`, `Alternate Art`, …). Riftbound uses it for the foil default. */
    val rarity: String? = null,
    /** Scryfall `released_at` (`YYYY-MM-DD`) when the catalog object included it. */
    val releasedAt: String? = null,
) {
    /** Pokémon has no foil price. Magic keeps the foil EUR when the copy is foil. */
    fun priceForExport(foil: Boolean): String? =
        if (game == Game.POKEMON || !foil) priceEur else priceEurFoil?.takeIf { it.isNotBlank() } ?: priceEur

    /** Drop holo amounts so they cannot be shown, saved, or exported for Pokémon. */
    fun withoutPokemonFoil(): IdentifiedCard =
        if (game != Game.POKEMON) this else copy(priceEurFoil = null, priceUsdFoil = null)

    fun confidenceLabel(): String? {
        val c = matchConfidence ?: return null
        val pct = (c * 100f).toInt().coerceIn(0, 100)
        return "$pct%"
    }

    /** Stable id of the print evaluateAutoMatch scored, shared with the same-card lock. */
    fun identityKey(): String =
        scryfallId
            ?: tcgdexId
            ?: "$game|$setCode|$collectorNumber|$name"
}
