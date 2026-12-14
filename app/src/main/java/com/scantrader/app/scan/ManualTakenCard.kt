package com.scantrader.app.scan

import com.scantrader.app.data.model.IdentifiedCard

/** Who took the last card: the auto-scan, or the user (shutter or manual search). */
enum class TakenBy(val logValue: String) { AUTO("auto"), MANUAL("manual") }

/**
 * A card taken by hand: the shutter, or the manual search after a failed shot.
 * It is never blocked by the "not twice in a row" rule, but it becomes the last
 * taken card, so the next auto-scan accept of the same printing is skipped.
 */
class ManualTakenCard {
    data class Noted(
        val card: IdentifiedCard,
        /** [IdentifiedCard.identityKey] of [card], used to arm the still-in-frame guard. */
        val key: String,
        val name: String?,
    )

    private var open = false
    private var shown = false
    private var top: IdentifiedCard? = null
    private var saved: IdentifiedCard? = null

    val isOpen: Boolean get() = open

    /** A shutter press, or the manual search opening the confirmation. */
    fun begin() {
        if (open) return
        open = true
        shown = false
        top = null
        saved = null
    }

    /** Top candidate of the manual shot, kept even if the search later clears the results. */
    fun noteTop(card: IdentifiedCard?) {
        if (open && card != null) top = card
    }

    /** Confirmation is on screen. */
    fun noteShown() {
        if (open) shown = true
    }

    /** Card written by the confirmation: the version the user chose wins over the top candidate. */
    fun noteSaved(card: IdentifiedCard) {
        if (open) saved = card
    }

    /**
     * Confirmation closed after it was shown. Returns the card to remember as last
     * taken, or null when nothing was recognized or saved. Closes the manual card.
     * Before the confirmation is shown (for example the app resumes during the
     * capture) nothing is closed.
     */
    fun closeIfShown(): Noted? {
        if (!open || !shown) return null
        val card = saved ?: top
        open = false
        shown = false
        top = null
        saved = null
        return card?.let { Noted(it, it.identityKey(), it.name) }
    }

    fun clear() {
        open = false
        shown = false
        top = null
        saved = null
    }

    companion object {
        fun logLine(card: IdentifiedCard): String =
            "manual: noted last printing set=${card.setCode} cn=${card.collectorNumber} " +
                "lang=${card.printedLang ?: card.catalogLang} finish=${card.finish ?: "standard"}"
    }
}
