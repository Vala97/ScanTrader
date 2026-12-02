package com.scantrader.app.data.catalog

import com.scantrader.app.data.model.Game

/**
 * Where the automatic price of a game comes from («Fonte prezzo» in Impostazioni).
 * Only Magic has a real choice today; the other games show their single source.
 */
enum class PriceSource(val label: String) {
    /** Current behaviour: Magic uses CardTrader with the token, otherwise Scryfall. */
    AUTO("Automatico"),
    CARDTRADER("CardTrader"),
    SCRYFALL("Scryfall (Cardmarket)"),
    CARDMARKET("Cardmarket (TCGdex)"),
    ;

    companion object {
        /** Choices for [game], default first. Empty when the game has no market lookup. */
        fun optionsFor(game: Game): List<PriceSource> = when (game) {
            Game.MTG -> listOf(AUTO, CARDTRADER, SCRYFALL)
            Game.POKEMON -> listOf(CARDMARKET)
            Game.ONE_PIECE, Game.RIFTBOUND, Game.YUGIOH, Game.DRAGON_BALL, Game.UNION_ARENA -> listOf(CARDTRADER)
            Game.OTHER -> emptyList()
        }

        /** Games listed under «Fonte prezzo», in the order shown. */
        val GAMES: List<Game> = Game.entries.filter { optionsFor(it).isNotEmpty() }

        /** Stored value, or the default when missing or not offered for [game]. */
        fun parse(game: Game, raw: String?): PriceSource {
            val options = optionsFor(game)
            val parsed = raw?.let { value -> entries.firstOrNull { it.name == value } }
            return parsed?.takeIf { it in options } ?: options.firstOrNull() ?: AUTO
        }

        /**
         * One line under the choice: what is used, the fallback, and whether the
         * amount follows the condition of the copy.
         */
        fun describe(game: Game, source: PriceSource): String = when (game) {
            Game.MTG -> when (source) {
                AUTO, CARDTRADER ->
                    "Stima CardTrader per lingua e condizione (serve il token). " +
                        "Senza token o senza annunci: Scryfall (media Cardmarket), uguale per ogni condizione."
                SCRYFALL ->
                    "Scryfall (media Cardmarket): il prezzo non cambia con la condizione. " +
                        "Se Scryfall non ha prezzo e c’è il token: stima CardTrader."
                CARDMARKET -> ""
            }
            Game.POKEMON -> "Media Cardmarket (TCGdex): il prezzo non cambia con la condizione."
            Game.OTHER -> ""
            else -> "Stima CardTrader per lingua e condizione. Serve il token; senza, nessun prezzo."
        }

        /** True when the amount from [source] does not follow the copy's condition. */
        fun ignoresCondition(source: String?): Boolean {
            val s = source?.trim().orEmpty()
            return s.equals(ScryfallEur.EXACT, ignoreCase = true) ||
                s.equals(ScryfallEur.APPROX, ignoreCase = true) ||
                s.equals("Cardmarket", ignoreCase = true)
        }
    }
}
