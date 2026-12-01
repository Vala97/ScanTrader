package com.scantrader.app.ui.confirm

import com.scantrader.app.data.model.IdentifiedCard

/**
 * Selection / save rules for the confirm sheet, including prints that are
 * not in the original scan-candidate list.
 */
object ConfirmSelection {
    fun sameCard(a: IdentifiedCard?, b: IdentifiedCard?): Boolean {
        if (a == null || b == null) return false
        return a.setCode == b.setCode &&
            a.collectorNumber == b.collectorNumber &&
            a.name == b.name &&
            (a.scryfallId ?: "") == (b.scryfallId ?: "")
    }

    fun canSave(
        card: IdentifiedCard,
        candidates: List<IdentifiedCard>,
        printings: List<IdentifiedCard>,
    ): Boolean {
        val key = card.identityKey()
        return candidates.any { it.identityKey() == key } || printings.any { it.identityKey() == key }
    }

    /**
     * When false, the UI must keep [selected] (the user picked another print,
     * or the live list still contains it).
     */
    fun shouldFollowLiveList(
        selected: IdentifiedCard?,
        preferred: IdentifiedCard?,
        candidates: List<IdentifiedCard>,
        printings: List<IdentifiedCard>,
        userPicked: Boolean,
        lockedMismatch: Boolean,
    ): Boolean {
        if (userPicked && selected != null) return false
        val known = candidates + printings
        val missing = selected == null || known.none { sameCard(it, selected) }
        return (missing || lockedMismatch) && selected != preferred
    }
}
