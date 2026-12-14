package com.scantrader.app.scan

import com.scantrader.app.data.model.IdentifiedCard

/** Who took the last card: the auto-scan, or the user (shutter or manual search). */
enum class TakenBy(val logValue: String) { AUTO("auto"), MANUAL("manual") }

/**
 * A card taken by hand: the shutter, or the manual search after a failed shot.
 * It is never blocked by the "not twice in a row" rule. Only a card actually
 * saved from that confirmation becomes the last taken card, so the next
 * auto-scan accept of the same printing is skipped. A confirmation closed
 * without saving (discarded) changes nothing.
 */
class ManualTakenCard {
    data class Noted(
        val card: IdentifiedCard,
        /** [IdentifiedCard.identityKey] of [card], used to arm the still-in-frame guard. */
        val key: String,
        val name: String?,
    )

    /** Result of closing a manual confirmation. */
    sealed class Closed {
        /** Saved: [noted] is the card to remember as last taken. */
        data class Saved(val noted: Noted) : Closed()

        /** Closed without saving: the last taken card and the in-frame guard stay as they were. */
        object Discarded : Closed()
    }

    private var open = false
    private var shown = false
    private var saved: IdentifiedCard? = null

    val isOpen: Boolean get() = open

    /** A shutter press, or the manual search opening the confirmation. */
    fun begin() {
        if (open) return
        open = true
        shown = false
        saved = null
    }

    /** Confirmation is on screen. */
    fun noteShown() {
        if (open) shown = true
    }

    /** Card written by the confirmation: the version the user chose. */
    fun noteSaved(card: IdentifiedCard) {
        if (open) saved = card
    }

    /**
     * Confirmation closed after it was shown. Returns [Closed.Saved] when a card
     * was saved there, [Closed.Discarded] when it was closed without saving, or
     * null when no manual confirmation is open. Closes the manual card.
     * Before the confirmation is shown (for example the app resumes during the
     * capture) nothing is closed.
     */
    fun closeIfShown(): Closed? {
        if (!open || !shown) return null
        val card = saved
        open = false
        shown = false
        saved = null
        return if (card != null) {
            Closed.Saved(Noted(card, card.identityKey(), card.name))
        } else {
            Closed.Discarded
        }
    }

    fun clear() {
        open = false
        shown = false
        saved = null
    }

    companion object {
        fun logLine(card: IdentifiedCard): String =
            "manual: noted last printing set=" + card.setCode + " cn=" + card.collectorNumber +
                " lang=" + (card.printedLang ?: card.catalogLang) + " finish=" + (card.finish ?: "standard")
    }
}
