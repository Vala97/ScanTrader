package com.scantrader.app

import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.scan.AutosaveDuplicateGuard
import com.scantrader.app.scan.ConsecutivePrintingGuard
import com.scantrader.app.scan.ManualShutter
import com.scantrader.app.scan.ManualTakenCard
import com.scantrader.app.scan.TakenBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Manual vs auto "not twice in a row": a manual shot is never blocked, but the
 * card taken by hand becomes the last taken card for the next auto-scan accept.
 * Mirrors ScanViewModel: auto accept notes the card, the manual confirmation
 * notes it when it closes after a save, and that close arms the still-in-frame
 * guard. A manual confirmation closed without saving changes nothing.
 */
class ManualSameCardBlockTest {
    private fun card(
        name: String,
        set: String,
        cn: String,
        lang: String?,
        finish: String? = null,
    ) = IdentifiedCard(
        game = Game.MTG,
        name = name,
        setCode = set,
        setName = set,
        collectorNumber = cn,
        scryfallId = "$set-$cn",
        catalogLang = lang,
        finish = finish,
    )

    private val a = card("Tangled Islet", "blb", "280", "en", finish = "nonfoil+foil")
    private val b = card("Teoria Perfezionata", "fra", "34", "it")

    private inner class Scan {
        val consecutive = ConsecutivePrintingGuard()
        val duplicate = AutosaveDuplicateGuard()
        val manual = ManualTakenCard()
        var autoOn = true

        /** Auto frame that passes the match gate. True when it is accepted (saved). */
        fun autoFrame(top: IdentifiedCard): Boolean {
            duplicate.observe(ParsedCardText(top.name, top.collectorNumber, top.setCode, 100))
            val blocked = ManualShutter.blockRepeatPrinting(autoMode = true, sameAsLast = consecutive.sameAsLast(top))
            val duplicateBlocked = !duplicate.allowAutoSave(top.identityKey())
            if (blocked || duplicateBlocked) return false
            consecutive.noteAccepted(top, TakenBy.AUTO)
            autoLockKey = top.identityKey()
            autoLockName = top.name
            return true
        }

        private var autoLockKey: String? = null
        private var autoLockName: String? = null

        /** Shutter press and result. The manual shot is never checked against the block. */
        fun manualShot(top: IdentifiedCard?) {
            manual.begin()
            assertFalse(
                ManualShutter.blockRepeatPrinting(
                    autoMode = false,
                    sameAsLast = top != null && consecutive.sameAsLast(top),
                ),
            )
            manual.noteShown()
        }

        /** Manual search opens the confirmation (search button or failed shot). */
        fun manualSearch() {
            manual.begin()
            manual.noteShown()
        }

        fun saveInConfirm(saved: IdentifiedCard) = manual.noteSaved(saved)

        /** Confirmation closes, then scanning resumes. */
        fun closeConfirm() {
            when (val closed = manual.closeIfShown()) {
                is ManualTakenCard.Closed.Saved -> {
                    consecutive.noteAccepted(closed.noted.card, TakenBy.MANUAL)
                    duplicate.onOverlayClosed(closed.noted.key, closed.noted.name)
                }
                ManualTakenCard.Closed.Discarded -> Unit
                null -> duplicate.onOverlayClosed(autoLockKey, autoLockName)
            }
            autoLockKey = null
            autoLockName = null
        }

        fun removeAndPutBack() = duplicate.noteSceneChanged()

        fun toggleAuto() {
            autoOn = !autoOn
            // setAutoScan clears the locks and the in-frame guard, not the consecutive memory.
            duplicate.clear()
        }
    }

    @Test
    fun manualAThenAutoAIsBlocked() {
        val s = Scan()
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        s.removeAndPutBack()
        assertFalse(s.autoFrame(a))
        assertEquals(TakenBy.MANUAL, s.consecutive.lastTakenBy)
    }

    @Test
    fun manualATwiceIsAllowedBothTimes() {
        val s = Scan()
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        // Second shutter press on the same card: never blocked, saved again.
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        assertTrue(s.consecutive.sameAsLast(a))
    }

    @Test
    fun manualAThenAutoBThenAutoAIsAllowed() {
        val s = Scan()
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        s.removeAndPutBack()
        assertTrue(s.autoFrame(b))
        s.closeConfirm()
        s.removeAndPutBack()
        assertTrue(s.autoFrame(a))
        assertEquals(TakenBy.AUTO, s.consecutive.lastTakenBy)
    }

    @Test
    fun removedAndPutBackStaysBlockedForAuto() {
        val s = Scan()
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        s.removeAndPutBack()
        assertTrue(s.duplicate.allowAutoSave(a.identityKey()))
        assertFalse(s.autoFrame(a))
    }

    @Test
    fun discardedManualAThenAutoAIsAllowed() {
        val s = Scan()
        s.manualShot(a)
        s.closeConfirm() // closed without saving
        assertFalse(s.duplicate.holdingSameCard())
        assertTrue(s.autoFrame(a))
    }

    @Test
    fun discardedManualAfterSavedBKeepsBAsLast() {
        val s = Scan()
        s.manualShot(b)
        s.saveInConfirm(b)
        s.closeConfirm()
        s.removeAndPutBack()
        s.manualShot(a)
        s.closeConfirm() // discarded
        assertTrue(s.consecutive.sameAsLast(b))
        assertEquals(TakenBy.MANUAL, s.consecutive.lastTakenBy)
        assertFalse(s.autoFrame(b))
        s.removeAndPutBack()
        assertTrue(s.autoFrame(a))
    }

    @Test
    fun discardedManualSearchKeepsLastTaken() {
        val s = Scan()
        s.manualShot(b)
        s.saveInConfirm(b)
        s.closeConfirm()
        s.manualSearch()
        s.closeConfirm() // nothing saved
        s.removeAndPutBack()
        assertFalse(s.autoFrame(b))
    }

    @Test
    fun manualAWithoutResolvedLanguageIsBlockedWhileFramed() {
        val s = Scan()
        val unknown = a.copy(catalogLang = null, printedLang = null)
        s.manualShot(unknown)
        s.saveInConfirm(unknown)
        s.closeConfirm()
        assertFalse(s.consecutive.sameAsLast(unknown))
        assertFalse(s.autoFrame(unknown))
        assertTrue(s.duplicate.holdingSameCard())
    }

    @Test
    fun togglingAutoKeepsTheBlock() {
        val s = Scan()
        s.toggleAuto() // auto off
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        s.toggleAuto() // auto on again
        s.removeAndPutBack()
        assertFalse(s.autoFrame(a))
    }

    @Test
    fun cardSavedFromManualSearchCountsAsLast() {
        val s = Scan()
        s.manualShot(null) // shot found nothing
        s.manualSearch()
        s.saveInConfirm(a)
        s.closeConfirm()
        s.removeAndPutBack()
        assertFalse(s.autoFrame(a))
        assertEquals(TakenBy.MANUAL, s.consecutive.lastTakenBy)
    }

    @Test
    fun versionChosenInConfirmIsTheOneRecorded() {
        val s = Scan()
        val etched = a.copy(finish = "etched", scryfallId = "blb-280-etched")
        s.manualShot(a)
        s.saveInConfirm(etched)
        s.closeConfirm()
        s.removeAndPutBack()
        assertTrue(s.autoFrame(a))
    }

    @Test
    fun otherLanguageOrVariantIsAllowed() {
        val s = Scan()
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        s.removeAndPutBack()
        assertTrue(s.autoFrame(a.copy(catalogLang = "it")))
        val s2 = Scan()
        s2.manualShot(a)
        s2.saveInConfirm(a)
        s2.closeConfirm()
        s2.removeAndPutBack()
        assertTrue(s2.autoFrame(a.copy(finish = "etched")))
    }

    @Test
    fun foilAndNonFoilOfTheSamePrintingAreBlocked() {
        val s = Scan()
        s.manualShot(a)
        s.saveInConfirm(a)
        s.closeConfirm()
        s.removeAndPutBack()
        // Same catalog object: foil and non-foil share the finishes token.
        assertFalse(s.autoFrame(a.copy(name = "Tangled Islet")))
    }

    @Test
    fun manualCardIsNotedOnlyAfterItsConfirmationWasShown() {
        val m = ManualTakenCard()
        m.begin()
        assertNull(m.closeIfShown())
        assertTrue(m.isOpen)
        m.noteShown()
        m.noteSaved(a)
        assertEquals(a, (m.closeIfShown() as? ManualTakenCard.Closed.Saved)?.noted?.card)
        assertFalse(m.isOpen)
        assertNull(m.closeIfShown())
        m.begin()
        m.noteShown()
        assertEquals(ManualTakenCard.Closed.Discarded, m.closeIfShown())
    }

    @Test
    fun manualLogLineHasThePrinting() {
        assertEquals(
            "manual: noted last printing set=blb cn=280 lang=en finish=nonfoil+foil",
            ManualTakenCard.logLine(a),
        )
    }
}
