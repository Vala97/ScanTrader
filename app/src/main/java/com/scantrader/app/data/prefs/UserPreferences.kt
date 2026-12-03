package com.scantrader.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.scantrader.app.data.catalog.ConditionCaps
import com.scantrader.app.data.catalog.PriceSource
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.ui.collection.CollectionBrowseState
import com.scantrader.app.ui.collection.decodeCollectionBrowse
import com.scantrader.app.ui.collection.encodeCollectionBrowse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

class UserPreferences(private val context: Context) {
    val defaults: Flow<ScanDefaults> = context.dataStore.data.map { prefs ->
        ScanDefaults(
            language = prefs[LANGUAGE]?.let { runCatching { CardLanguage.valueOf(it) }.getOrNull() }
                ?: CardLanguage.ENGLISH,
            condition = prefs[CONDITION]?.let { runCatching { CardCondition.valueOf(it) }.getOrNull() }
                ?: CardCondition.NEAR_MINT,
            cameraId = prefs[CAMERA_ID]?.takeIf { it.isNotBlank() },
            lensKey = prefs[LENS_KEY]?.takeIf { it.isNotBlank() }
                ?: prefs[CAMERA_ID]?.takeIf { it.isNotBlank() }?.let { "cam:$it" },
            zoomRatio = prefs[ZOOM_RATIO]?.takeIf { it.isFinite() && it > 0f } ?: 1f,
            autoSaveWaitSeconds = prefs[AUTO_SAVE_WAIT_SECONDS]
                ?.takeIf { it in AUTO_SAVE_WAIT_RANGE }
                ?: 0,
            detectCardLanguage = prefs[DETECT_LANGUAGE] ?: true,
            autoSaveConfidencePercent = prefs[AUTO_SAVE_CONFIDENCE]
                ?.takeIf { it in AUTO_SAVE_CONFIDENCE_RANGE }
                ?: AUTO_SAVE_CONFIDENCE_DEFAULT,
            showDebugInfo = prefs[SHOW_DEBUG_INFO] ?: false,
            diagnosticLogs = prefs[DIAGNOSTIC_LOGS] ?: false,
            neuralPromptShown = prefs[NEURAL_PROMPT_SHOWN] ?: false,
            onboardingCompleted = prefs[ONBOARDING_COMPLETED] ?: false,
            autoUpdateCheck = prefs[AUTO_UPDATE_CHECK] ?: true,
            recognitionSound = prefs[RECOGNITION_SOUND] ?: true,
            lastCardBarCollapsed = prefs[LAST_CARD_BAR_COLLAPSED] ?: false,
        )
    }

    /** Share of the Near Mint price each worse condition may show (CardTrader). */
    val conditionCaps: Flow<ConditionCaps> = context.dataStore.data.map { prefs ->
        ConditionCaps(
            slightlyPlayed = prefs[CAP_SP] ?: ConditionCaps.DEFAULT_SP,
            moderatelyPlayed = prefs[CAP_MP] ?: ConditionCaps.DEFAULT_MP,
            heavilyPlayed = prefs[CAP_HP] ?: ConditionCaps.DEFAULT_HP,
            poor = prefs[CAP_POOR] ?: ConditionCaps.DEFAULT_POOR,
        ).normalized()
    }

    suspend fun currentConditionCaps(): ConditionCaps = conditionCaps.first()

    suspend fun setConditionCaps(caps: ConditionCaps) {
        val safe = caps.normalized()
        context.dataStore.edit { prefs ->
            prefs[CAP_SP] = safe.slightlyPlayed
            prefs[CAP_MP] = safe.moderatelyPlayed
            prefs[CAP_HP] = safe.heavilyPlayed
            prefs[CAP_POOR] = safe.poor
        }
    }

    /** Back to 80 / 65 / 50 / 35. */
    suspend fun resetConditionCaps() {
        context.dataStore.edit { prefs ->
            prefs.remove(CAP_SP)
            prefs.remove(CAP_MP)
            prefs.remove(CAP_HP)
            prefs.remove(CAP_POOR)
        }
    }

    /** «Fonte prezzo» per game. A missing key is the game's default (Automatico for Magic). */
    val priceSources: Flow<Map<Game, PriceSource>> = context.dataStore.data.map { prefs ->
        PriceSource.GAMES.associateWith { game -> PriceSource.parse(game, prefs[priceSourceKey(game)]) }
    }

    suspend fun priceSource(game: Game): PriceSource =
        PriceSource.parse(game, context.dataStore.data.first()[priceSourceKey(game)])

    suspend fun setPriceSource(game: Game, source: PriceSource) {
        if (source !in PriceSource.optionsFor(game)) return
        context.dataStore.edit { it[priceSourceKey(game)] = source.name }
    }

    private fun priceSourceKey(game: Game) = stringPreferencesKey("price_source_${game.csvLabel}")

    suspend fun setLanguage(language: CardLanguage) {
        context.dataStore.edit { it[LANGUAGE] = language.name }
    }

    suspend fun setCondition(condition: CardCondition) {
        context.dataStore.edit { it[CONDITION] = condition.name }
    }

    suspend fun setZoomRatio(ratio: Float) {
        val safe = ratio.takeIf { it.isFinite() && it > 0f } ?: return
        context.dataStore.edit { it[ZOOM_RATIO] = safe }
    }

    /** Persists the lens. A null zoom leaves the last pinch-zoom untouched. */
    suspend fun setLensChoice(lensKey: String, cameraId: String?, zoomRatio: Float?) {
        context.dataStore.edit { prefs ->
            prefs[LENS_KEY] = lensKey
            if (cameraId.isNullOrBlank()) prefs.remove(CAMERA_ID) else prefs[CAMERA_ID] = cameraId
            if (zoomRatio != null && zoomRatio.isFinite() && zoomRatio > 0f) {
                prefs[ZOOM_RATIO] = zoomRatio
            }
        }
    }

    suspend fun setAutoSaveWaitSeconds(seconds: Int) {
        val safe = seconds.coerceIn(AUTO_SAVE_WAIT_RANGE)
        context.dataStore.edit { it[AUTO_SAVE_WAIT_SECONDS] = safe }
    }

    suspend fun setDetectCardLanguage(enabled: Boolean) {
        context.dataStore.edit { it[DETECT_LANGUAGE] = enabled }
    }

    suspend fun setAutoSaveConfidencePercent(percent: Int) {
        val safe = percent.takeIf { it in AUTO_SAVE_CONFIDENCE_RANGE } ?: return
        context.dataStore.edit { it[AUTO_SAVE_CONFIDENCE] = safe }
    }

    suspend fun setShowDebugInfo(enabled: Boolean) {
        context.dataStore.edit { it[SHOW_DEBUG_INFO] = enabled }
    }

    suspend fun setDiagnosticLogs(enabled: Boolean) {
        context.dataStore.edit { it[DIAGNOSTIC_LOGS] = enabled }
    }

    suspend fun setRecognitionSound(enabled: Boolean) {
        context.dataStore.edit { it[RECOGNITION_SOUND] = enabled }
    }

    suspend fun setLastCardBarCollapsed(collapsed: Boolean) {
        context.dataStore.edit { it[LAST_CARD_BAR_COLLAPSED] = collapsed }
    }

    suspend fun setAutoUpdateCheck(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_UPDATE_CHECK] = enabled }
    }

    suspend fun setNeuralPromptShown(shown: Boolean) {
        context.dataStore.edit { it[NEURAL_PROMPT_SHOWN] = shown }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { it[ONBOARDING_COMPLETED] = completed }
    }

    /** Introduction finished or skipped. Also retires the old pack dialog. */
    suspend fun completeOnboarding() {
        context.dataStore.edit { prefs ->
            prefs[ONBOARDING_COMPLETED] = true
            prefs[NEURAL_PROMPT_SHOWN] = true
        }
    }

    suspend fun currentDefaults(): ScanDefaults = defaults.first()

    suspend fun appUpdateCheckedAt(): Long =
        context.dataStore.data.first()[UPDATE_CHECKED_AT] ?: 0L

    suspend fun setAppUpdateCheckedAt(epochMs: Long) {
        context.dataStore.edit { it[UPDATE_CHECKED_AT] = epochMs }
    }

    suspend fun mtgCatalogCheckedAt(): Long =
        context.dataStore.data.first()[MTG_CATALOG_CHECKED_AT] ?: 0L

    suspend fun setMtgCatalogCheckedAt(epochMs: Long) {
        context.dataStore.edit { it[MTG_CATALOG_CHECKED_AT] = epochMs }
    }

    suspend fun mtgCatalogRemoteVersion(): String? =
        context.dataStore.data.first()[MTG_CATALOG_REMOTE]?.takeIf { it.isNotBlank() }

    suspend fun setMtgCatalogRemoteVersion(version: String?) {
        context.dataStore.edit { prefs ->
            if (version.isNullOrBlank()) prefs.remove(MTG_CATALOG_REMOTE) else prefs[MTG_CATALOG_REMOTE] = version
        }
    }

    suspend fun pokemonCatalogCheckedAt(): Long =
        context.dataStore.data.first()[POKEMON_CATALOG_CHECKED_AT] ?: 0L

    suspend fun setPokemonCatalogCheckedAt(epochMs: Long) {
        context.dataStore.edit { it[POKEMON_CATALOG_CHECKED_AT] = epochMs }
    }

    suspend fun pokemonCatalogRemoteVersion(): String? =
        context.dataStore.data.first()[POKEMON_CATALOG_REMOTE]?.takeIf { it.isNotBlank() }

    suspend fun setPokemonCatalogRemoteVersion(version: String?) {
        context.dataStore.edit { prefs ->
            if (version.isNullOrBlank()) prefs.remove(POKEMON_CATALOG_REMOTE) else prefs[POKEMON_CATALOG_REMOTE] = version
        }
    }

    suspend fun expansionsSyncedAt(): Long =
        context.dataStore.data.first()[EXPANSIONS_SYNCED_AT] ?: 0L

    suspend fun setExpansionsSyncedAt(epochMs: Long) {
        context.dataStore.edit { it[EXPANSIONS_SYNCED_AT] = epochMs }
    }

    suspend fun pendingAppUpdate(): String? =
        context.dataStore.data.first()[PENDING_APP_UPDATE]?.takeIf { it.isNotBlank() }

    suspend fun setPendingAppUpdate(raw: String?) {
        context.dataStore.edit { prefs ->
            if (raw.isNullOrBlank()) prefs.remove(PENDING_APP_UPDATE) else prefs[PENDING_APP_UPDATE] = raw
        }
    }

    suspend fun collectionBrowse(collectionId: Long): CollectionBrowseState {
        val raw = context.dataStore.data.first()[browseKey(collectionId)]
        return decodeCollectionBrowse(raw)
    }

    suspend fun setCollectionBrowse(collectionId: Long, state: CollectionBrowseState) {
        val key = browseKey(collectionId)
        context.dataStore.edit { prefs ->
            if (!state.active && !state.filtersOpen) prefs.remove(key) else prefs[key] = encodeCollectionBrowse(state)
        }
    }

    private fun browseKey(collectionId: Long) = stringPreferencesKey("collection_browse_$collectionId")

    private companion object {
        val LANGUAGE = stringPreferencesKey("default_language")
        val CONDITION = stringPreferencesKey("default_condition")
        val CAMERA_ID = stringPreferencesKey("preferred_camera_id")
        val LENS_KEY = stringPreferencesKey("preferred_lens")
        val ZOOM_RATIO = floatPreferencesKey("scan_zoom_ratio")
        val AUTO_SAVE_WAIT_SECONDS = intPreferencesKey("auto_save_wait_seconds")
        val DETECT_LANGUAGE = booleanPreferencesKey("detect_card_language")
        val AUTO_SAVE_CONFIDENCE = intPreferencesKey("auto_save_confidence_percent")
        val SHOW_DEBUG_INFO = booleanPreferencesKey("show_debug_info")
        val DIAGNOSTIC_LOGS = booleanPreferencesKey("diagnostic_logs")
        val NEURAL_PROMPT_SHOWN = booleanPreferencesKey("neural_prompt_shown")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val AUTO_UPDATE_CHECK = booleanPreferencesKey("auto_update_check")
        val RECOGNITION_SOUND = booleanPreferencesKey("recognition_sound")
        val LAST_CARD_BAR_COLLAPSED = booleanPreferencesKey("scan_last_card_bar_collapsed")
        val UPDATE_CHECKED_AT = longPreferencesKey("app_update_checked_at")
        val MTG_CATALOG_CHECKED_AT = longPreferencesKey("mtg_catalog_checked_at")
        val MTG_CATALOG_REMOTE = stringPreferencesKey("mtg_catalog_remote_version")
        val POKEMON_CATALOG_CHECKED_AT = longPreferencesKey("pokemon_catalog_checked_at")
        val POKEMON_CATALOG_REMOTE = stringPreferencesKey("pokemon_catalog_remote_version")
        val EXPANSIONS_SYNCED_AT = longPreferencesKey("ct_expansions_synced_at")
        val PENDING_APP_UPDATE = stringPreferencesKey("app_update_pending")
        val CAP_SP = intPreferencesKey("condition_cap_slightly_played")
        val CAP_MP = intPreferencesKey("condition_cap_moderately_played")
        val CAP_HP = intPreferencesKey("condition_cap_heavily_played")
        val CAP_POOR = intPreferencesKey("condition_cap_poor")
    }
}

/** Inclusive seconds for auto-save wait (0 = disabled). */
val AUTO_SAVE_WAIT_RANGE = 0..60

/** Inclusive percent range for the autosave confidence slider. */
val AUTO_SAVE_CONFIDENCE_RANGE = 50..99

/**
 * Current strict bar in [com.scantrader.app.vision.MatchFusion.AUTO_CONFIDENCE_MIN],
 * as a whole percent. 0.74 is exactly 74.
 */
const val AUTO_SAVE_CONFIDENCE_DEFAULT = 74

data class ScanDefaults(
    val language: CardLanguage,
    val condition: CardCondition,
    val cameraId: String? = null,
    val lensKey: String? = null,
    val zoomRatio: Float = 1f,
    val autoSaveWaitSeconds: Int = 0,
    /** When true, confirm preselects the language read on the card. */
    val detectCardLanguage: Boolean = true,
    /** Autosave only when match confidence is at least this percent. */
    val autoSaveConfidencePercent: Int = AUTO_SAVE_CONFIDENCE_DEFAULT,
    /** Technical confirm copy, such as the «Conferma a mano» banner. */
    val showDebugInfo: Boolean = false,
    /** Detailed `ScanTrader` logcat lines in release builds. Debug builds always log. */
    val diagnosticLogs: Boolean = false,
    /** The first-launch pack dialog was answered. Skips the introduction. */
    val neuralPromptShown: Boolean = false,
    /** The introduction was finished, skipped, or replaced an answered pack prompt. */
    val onboardingCompleted: Boolean = false,
    /** Daily GitHub release check. A manual check ignores this. */
    val autoUpdateCheck: Boolean = true,
    /** Beep when auto-scan recognizes a card. Silent and vibrate stay quiet. */
    val recognitionSound: Boolean = true,
    /** Last-card bar on the scan screen. False shows the full card lines. */
    val lastCardBarCollapsed: Boolean = false,
)
