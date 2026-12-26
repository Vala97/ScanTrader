package com.scantrader.app.scan

import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.vision.ImageFingerprint
import com.scantrader.app.vision.MatchFusion
import kotlinx.coroutines.flow.MutableStateFlow

class ScanSession {
    var game: Game = Game.MTG

    /**
     * True after the user picks Pokémon or Magic on this scan visit.
     * Survives confirm → pop back to the camera. Cleared when the scan
     * screen's ViewModel is destroyed (leaving scan), not by [resetResults].
     */
    var gameChosen: Boolean = false
    var targetCollectionId: Long? = null
    var ocrText: String = ""
    var parsed: ParsedCardText? = null

    /**
     * Live list the confirm screen collects. [resetResults] clears it, so a lookup
     * for the next card cannot keep showing the previous match.
     */
    val candidatesFlow = MutableStateFlow<List<IdentifiedCard>>(emptyList())
    var candidates: List<IdentifiedCard>
        get() = candidatesFlow.value
        set(value) { candidatesFlow.value = value }

    var errorMessage: String? = null
    /** Gate for the top candidate of the last scan. Drives confirm auto-save. */
    var autoMatch: MatchFusion.AutoMatchDecision? = null
    /** [IdentifiedCard.identityKey] of the card [autoMatch] scored. */
    var autoMatchCardKey: String? = null
    /** Fingerprint of last scan crop — used to re-rank manual catalog searches. */
    var queryFingerprint: ImageFingerprint.Result? = null

    /** Lighting / optics prefs survive confirm → back-to-scan (not cleared by resetResults). */
    var torchOn: Boolean = false
    var lightIntensity: Float = 0.75f
    var autoScan: Boolean = false

    /**
     * The confirmation currently shown came from the shutter (or a failed
     * shutter that fell through to search), not from an auto-scan hit.
     * Not cleared by [resetResults], so the sheet still refuses autosave.
     */
    var manualConfirm: Boolean = false

    /**
     * Card taken by hand (shutter or manual search), shared by the scan and the
     * confirm ViewModels. Noted as last taken when that confirmation closes
     * after a save; a discarded confirmation does not count.
     */
    val manualTaken = ManualTakenCard()
    /**
     * Last framing: pinch zoom or the lens-picker preset, whichever the user left.
     * Restored after the camera binds again. Not cleared by [resetResults].
     */
    var zoomRatio: Float = 1f
    var cameraId: String? = null
    /** LensCatalog key: auto, cam:id, or zoom:ratio. Same lifetime as [zoomRatio]. */
    var lensKey: String? = null

    /**
     * First measured scanner view, in pixels. The card guide keeps this
     * rectangle across confirm → scan so a new preview aspect cannot move it.
     * Not cleared by [resetResults].
     */
    var guideViewWidth: Float = 0f
    var guideViewHeight: Float = 0f

    /** Last language/condition chosen on confirm — reused until settings override. */
    var language: CardLanguage? = null

    /** Evidence for the last confident [language]. A failed lookup must not replace it. */
    var languageEvidence: String? = null

    /**
     * Language resolved on the scan that opened confirm. Null when that scan
     * was not confident, so confirm keeps [language].
     */
    var pendingLanguage: com.scantrader.app.data.catalog.CardLanguageDetector.Detection? = null
    var condition: CardCondition? = null

    /**
     * True while a background rules-strip OCR is still filling [ocrText].
     * Confirm waits briefly so Italian keywords can win before language detection.
     */
    @Volatile
    var rulesPending: Boolean = false

    /** Bumped when results reset or a new rules OCR starts, so a stale job cannot append. */
    @Volatile
    var ocrGeneration: Int = 0

    /**
     * Card accepted for autosave. Survives [resetResults] so a later frame
     * cannot drop the save by clearing the confirm list.
     */
    @Volatile
    var pendingAutoSave: IdentifiedCard? = null

    /** Last successful save this visit. Not cleared by [resetResults]. */
    val lastSaved = MutableStateFlow<LastSavedCard?>(null)

    /** Card in the guide during auto-scan. Not cleared by [resetResults]. */
    val framedCard = MutableStateFlow(FramedCard(FramedKind.ANALYZING, null))

    fun noteSaved(card: LastSavedCard) {
        lastSaved.value = card
        framedCard.value = AutoScanLive.framed(sameAsSaved = true, recognizedName = card.name)
    }

    fun noteFramed(sameAsSaved: Boolean, recognizedName: String?, sameIdentity: Boolean = sameAsSaved) {
        framedCard.value = AutoScanLive.framed(sameAsSaved, recognizedName, sameIdentity)
    }

    fun resetResults() {
        ocrText = ""
        parsed = null
        candidates = emptyList()
        errorMessage = null
        queryFingerprint = null
        autoMatch = null
        autoMatchCardKey = null
        rulesPending = false
        ocrGeneration++
    }
}
