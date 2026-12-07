package com.scantrader.app.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scantrader.app.ScanTraderApp
import com.scantrader.app.data.export.CollectionBackup
import com.scantrader.app.data.export.CollectionBackupIO
import com.scantrader.app.data.export.CollectionImportMode
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.prefs.ScanDefaults
import com.scantrader.app.scan.CameraDevices
import com.scantrader.app.scan.LensKind
import com.scantrader.app.scan.LensOption
import com.scantrader.app.scan.ScanDebug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(private val app: ScanTraderApp) : ViewModel() {
    val catalogStatus = MutableStateFlow(app.catalogUpdates.statusLines())

    fun refreshCatalogStatus() {
        catalogStatus.value = app.catalogUpdates.statusLines()
    }

    val defaults: StateFlow<ScanDefaults> =
        app.prefs.defaults.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ScanDefaults(CardLanguage.ENGLISH, CardCondition.NEAR_MINT),
        )
    val neuralPackState = app.neuralPack.mtgState
    val mtgCatalog = app.neuralPack.mtgCatalogStatus
    val pokemonPackState = app.neuralPack.pokemonState
    val pokemonCatalogs = app.pokemonCatalogs.ui
    val lensOptions = MutableStateFlow(CameraDevices.lensOptions(app))

    fun refreshLenses() {
        val fresh = CameraDevices.lensOptions(app)
        if (fresh.isEmpty() && lensOptions.value.isNotEmpty()) return
        lensOptions.value = fresh
    }

    fun setCondition(condition: CardCondition) {
        viewModelScope.launch { app.prefs.setCondition(condition) }
    }

    fun setLens(option: LensOption) {
        app.scanSession.lensKey = option.key
        app.scanSession.cameraId = option.cameraId
        val zoom = when (option.kind) {
            LensKind.ZOOM -> option.zoomRatio
            LensKind.CAMERA -> 1f
            LensKind.AUTOMATIC -> null
        }
        if (zoom != null) app.scanSession.zoomRatio = zoom
        viewModelScope.launch { app.prefs.setLensChoice(option.key, option.cameraId, zoom) }
    }

    fun setAutoSaveWaitSeconds(seconds: Int) {
        viewModelScope.launch { app.prefs.setAutoSaveWaitSeconds(seconds) }
    }

    fun setDetectCardLanguage(enabled: Boolean) {
        viewModelScope.launch { app.prefs.setDetectCardLanguage(enabled) }
    }

    fun setShowDebugInfo(enabled: Boolean) {
        viewModelScope.launch { app.prefs.setShowDebugInfo(enabled) }
    }

    fun setDiagnosticLogs(enabled: Boolean) {
        ScanDebug.diagnosticLogs = enabled
        viewModelScope.launch { app.prefs.setDiagnosticLogs(enabled) }
    }

    fun setRecognitionSound(enabled: Boolean) {
        viewModelScope.launch { app.prefs.setRecognitionSound(enabled) }
    }

    val appUpdate = app.appUpdates.state

    fun setAutoUpdateCheck(enabled: Boolean) {
        viewModelScope.launch { app.prefs.setAutoUpdateCheck(enabled) }
    }

    fun checkForAppUpdate() {
        app.appUpdates.checkNow()
    }

    fun installAppUpdate() = app.appUpdates.downloadAndInstall()

    fun dismissAppUpdate() = app.appUpdates.dismiss()

    fun openAppUpdateSettings() = app.appUpdates.openPermissionSettings()

    val conditionCaps: StateFlow<com.scantrader.app.data.catalog.ConditionCaps> =
        app.prefs.conditionCaps.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            com.scantrader.app.data.catalog.ConditionCaps.DEFAULT,
        )

    /** Saved normalized, so a worse condition never exceeds a better one. */
    fun setConditionCaps(caps: com.scantrader.app.data.catalog.ConditionCaps) {
        viewModelScope.launch { app.prefs.setConditionCaps(caps) }
    }

    fun resetConditionCaps() {
        viewModelScope.launch { app.prefs.resetConditionCaps() }
    }

    val priceSources: StateFlow<Map<Game, com.scantrader.app.data.catalog.PriceSource>> =
        app.prefs.priceSources.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            com.scantrader.app.data.catalog.PriceSource.GAMES.associateWith {
                com.scantrader.app.data.catalog.PriceSource.parse(it, null)
            },
        )

    fun setPriceSource(game: Game, source: com.scantrader.app.data.catalog.PriceSource) {
        viewModelScope.launch { app.prefs.setPriceSource(game, source) }
    }

    val hasCardTraderToken = MutableStateFlow(app.secrets.hasCardTraderToken())

    fun saveCardTraderToken(token: String) {
        app.secrets.setCardTraderToken(token)
        hasCardTraderToken.value = app.secrets.hasCardTraderToken()
    }

    fun clearCardTraderToken() {
        app.secrets.setCardTraderToken(null)
        hasCardTraderToken.value = false
    }

    fun downloadNeuralPack() {
        viewModelScope.launch {
            app.neuralPack.downloadAndInstall()
        }
    }

    fun deleteNeuralPack() {
        app.neuralPack.delete(Game.MTG)
    }

    fun deletePokemonPack() {
        app.neuralPack.delete(Game.POKEMON)
    }

    fun hasManualPokemonCatalog(): Boolean = app.neuralPack.hasManualPokemonCatalog()

    fun manualPokemonCardCount(): Int? = app.neuralPack.manualPokemonCardCount()

    fun importPokemonPack(uri: Uri) {
        viewModelScope.launch {
            app.neuralPack.importPokemonCatalog(uri)
        }
    }

    fun loadNeuralPack() {
        viewModelScope.launch {
            // Settings only reads the status: galleries load for the chosen game.
            app.neuralPack.refreshMtgIndex()
        }
    }

    fun refreshPokemonCatalogs() {
        app.pokemonCatalogs.refresh()
    }

    fun downloadPokemonCatalog(id: String) {
        app.pokemonCatalogs.download(id)
    }

    fun deletePokemonCatalog(id: String) {
        app.pokemonCatalogs.delete(id)
    }

    /** Name shown to friends in a shared collection. */
    val sharerName = app.sharer.name

    fun setSharerName(value: String) {
        app.sharer.setName(value)
    }

    val backupMessage = MutableStateFlow<String?>(null)
    val pendingBackup = MutableStateFlow<CollectionBackup?>(null)
    val backupBusy = MutableStateFlow(false)

    fun clearBackupMessage() {
        backupMessage.value = null
    }

    fun dismissPendingBackup() {
        pendingBackup.value = null
    }

    fun exportCollectionsBackup(context: Context) {
        if (backupBusy.value) return
        viewModelScope.launch {
            backupBusy.value = true
            try {
                val mirrorId = app.tracker.mirrorId
                val exclude = setOfNotNull(mirrorId)
                val backup = withContext(Dispatchers.IO) {
                    app.repository.exportBackup(exclude)
                }
                if (backup.collections.isEmpty()) {
                    backupMessage.value = "Nessuna collezione da esportare."
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    CollectionBackupIO.share(context, backup)
                }
                backupMessage.value = "Backup pronto · ${backup.collections.size} collezioni"
            } catch (t: Throwable) {
                backupMessage.value = t.message ?: "Esportazione non riuscita."
            } finally {
                backupBusy.value = false
            }
        }
    }

    fun prepareCollectionsImport(context: Context, uri: Uri) {
        if (backupBusy.value) return
        viewModelScope.launch {
            backupBusy.value = true
            try {
                val backup = withContext(Dispatchers.IO) {
                    CollectionBackupIO.read(context, uri)
                }
                if (backup.collections.isEmpty()) {
                    backupMessage.value = "Il backup non contiene collezioni."
                    pendingBackup.value = null
                } else {
                    pendingBackup.value = backup
                }
            } catch (t: Throwable) {
                pendingBackup.value = null
                backupMessage.value = CollectionBackup.importUserMessage(t)
            } finally {
                backupBusy.value = false
            }
        }
    }

    fun confirmCollectionsImport(mode: CollectionImportMode) {
        val backup = pendingBackup.value ?: return
        if (backupBusy.value) return
        viewModelScope.launch {
            backupBusy.value = true
            pendingBackup.value = null
            try {
                val mirrorId = app.tracker.mirrorId
                val exclude = setOfNotNull(mirrorId)
                val result = withContext(Dispatchers.IO) {
                    app.repository.importBackup(backup, mode, exclude)
                }
                backupMessage.value =
                    "Importate ${result.collections} collezioni · ${result.cards} carte"
            } catch (t: Throwable) {
                backupMessage.value = CollectionBackup.importUserMessage(t)
            } finally {
                backupBusy.value = false
            }
        }
    }

    companion object {
        fun factory(app: ScanTraderApp) = factoryOf { SettingsViewModel(app) }
    }
}
