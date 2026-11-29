package com.scantrader.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.scantrader.app.ScanTraderApp
import com.scantrader.app.data.export.CsvShare
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.db.CollectionWithCount
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.ui.collection.CollectionBrowseState
import com.scantrader.app.ui.collection.CollectionBrowser
import com.scantrader.app.ui.collection.CollectionSort
import com.scantrader.app.ui.collection.browseCollection
import com.scantrader.app.ui.collection.collectionCatalogSetNames
import com.scantrader.app.ui.collection.collectionConditionChoices
import com.scantrader.app.ui.collection.collectionLanguageChoices
import com.scantrader.app.ui.collection.collectionSearchDelay
import com.scantrader.app.ui.collection.collectionSetChoices
import com.scantrader.app.ui.onboarding.Onboarding
import com.scantrader.app.data.catalog.CatalogQueryDebounce
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.data.model.ParsedCardText
import com.scantrader.app.data.prefs.ScanDefaults
import com.scantrader.app.data.repo.RenameCollection
import com.scantrader.app.network.scryfall.ScryfallBusyException
import com.scantrader.app.data.catalog.KnownSetCodes
import com.scantrader.app.scan.AcceptedCandidateLock
import com.scantrader.app.scan.AutosaveDuplicateGuard
import com.scantrader.app.scan.ConsecutivePrintingGuard
import com.scantrader.app.scan.BackCamera
import com.scantrader.app.scan.CameraDevices
import com.scantrader.app.scan.FrameGate
import com.scantrader.app.scan.FrameNameGate
import com.scantrader.app.scan.FrameQuery
import com.scantrader.app.scan.LensCatalog
import com.scantrader.app.scan.LensKind
import com.scantrader.app.scan.LensOption
import com.scantrader.app.scan.RejectedSetCodes
import com.scantrader.app.scan.SetPrintingGuard
import com.scantrader.app.scan.SpeculativeCatalog
import com.scantrader.app.scan.StableTopAccept
import com.scantrader.app.scan.ZoomFraming
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(private val app: ScanTraderApp) : ViewModel() {
    val collections: StateFlow<List<CollectionWithCount>> =
        app.repository.collections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val showOnboarding: StateFlow<Boolean> = app.prefs.defaults
        .map { Onboarding.shouldShow(it.onboardingCompleted, it.neuralPromptShown) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    private val onboardingLaunchConsumed = AtomicBoolean(false)

    init {
        viewModelScope.launch { app.repository.ensureDefaultCollection() }
        viewModelScope.launch {
            val current = app.prefs.currentDefaults()
            if (current.neuralPromptShown && !current.onboardingCompleted) {
                app.prefs.setOnboardingCompleted(true)
            }
        }
        app.pokemonCatalogs.refresh()
        app.appUpdates.checkOnLaunch()
        app.expansionsSync.checkOnLaunch()
    }

    val appUpdate = app.appUpdates.state

    fun installAppUpdate() = app.appUpdates.downloadAndInstall()

    fun dismissAppUpdate() = app.appUpdates.dismiss()

    fun openAppUpdateSettings() = app.appUpdates.openPermissionSettings()

    /** True only the first time this process should open the introduction. */
    fun consumeOnboardingLaunch(): Boolean {
        if (!showOnboarding.value) return false
        return onboardingLaunchConsumed.compareAndSet(false, true)
    }

    fun create(name: String) {
        viewModelScope.launch { app.repository.createCollection(name) }
    }

    fun rename(id: Long, name: String, onDone: (RenameCollection) -> Unit) {
        viewModelScope.launch { onDone(app.repository.renameCollection(id, name)) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { app.repository.deleteCollection(id) }
    }

    companion object {
        fun factory(app: ScanTraderApp) = factoryOf { HomeViewModel(app) }
    }
}

@OptIn(FlowPreview::class)
class CollectionViewModel(
    private val app: ScanTraderApp,
    private val collectionId: Long,
) : ViewModel() {
    val collection: StateFlow<CollectionEntity?> =
        app.repository.collection(collectionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val cards: StateFlow<List<CardEntryEntity>> =
        app.repository.cards(collectionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val moveTargets: StateFlow<List<CollectionEntity>> =
        app.repository.collectionList()
            .map { rows ->
                val mirror = app.tracker.mirrorId
                rows.filter { it.id != collectionId && it.id != mirror }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val exporting = MutableStateFlow(false)
    val priceRefresh = MutableStateFlow(PriceRefreshState())
    private val priceRefreshRunning = AtomicBoolean(false)
    private val controls = MutableStateFlow(CollectionBrowseState())
    private val touched = AtomicBoolean(false)
    private val restored = MutableStateFlow(false)
    private val debouncedQuery = controls
        .map { it.query }
        .distinctUntilChanged()
        .debounce { collectionSearchDelay(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")
    private val catalogSetNames = cards
        .map { list ->
            withContext(Dispatchers.IO) {
                collectionCatalogSetNames(list) { game, code ->
                    runCatching { app.localSets.cachedSetNames(game, code) }.getOrDefault(emptyList())
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val browser: StateFlow<CollectionBrowser> = combine(
        cards,
        controls,
        debouncedQuery,
        catalogSetNames,
    ) { all, ctrl, query, names ->
        CollectionBrowser(
            controls = ctrl,
            result = browseCollection(all, ctrl.copy(query = query), names),
            sets = collectionSetChoices(all),
            languages = collectionLanguageChoices(all),
            conditions = collectionConditionChoices(all),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CollectionBrowser())

    init {
        viewModelScope.launch {
            val saved = app.prefs.collectionBrowse(collectionId)
            if (!touched.get()) controls.value = saved
            restored.value = true
        }
        viewModelScope.launch {
            restored.first { it }
            controls.debounce(200).collect { app.prefs.setCollectionBrowse(collectionId, it) }
        }
    }

    fun setQuery(text: String) = edit { it.copy(query = text) }

    fun toggleSet(value: String) = edit { it.copy(sets = toggle(it.sets, value)) }

    fun toggleLanguage(value: String) = edit { it.copy(languages = toggle(it.languages, value)) }

    fun toggleCondition(value: String) = edit { it.copy(conditions = toggle(it.conditions, value)) }

    fun toggleFoil(foil: Boolean) = edit { it.copy(foil = if (it.foil == foil) null else foil) }

    fun setSort(value: CollectionSort) = edit { it.copy(sort = value) }

    fun setFiltersOpen(open: Boolean) = edit { it.copy(filtersOpen = open) }

    fun clearBrowse() = edit { CollectionBrowseState(filtersOpen = it.filtersOpen) }

    private fun edit(transform: (CollectionBrowseState) -> CollectionBrowseState) {
        touched.set(true)
        controls.value = transform(controls.value)
    }

    private fun toggle(values: Set<String>, value: String): Set<String> =
        if (value in values) values - value else values + value

    fun share(context: Context) {
        if (exporting.value || cards.value.isEmpty()) return
        val snapshot = cards.value
        val name = collection.value?.name ?: "Collezione"
        viewModelScope.launch {
            exporting.value = true
            try {
                val (resolved, expansionCodes) = withContext(Dispatchers.IO) {
                    val filled = app.blueprintNames.fill(snapshot)
                    val codes = filled.associate { entry ->
                        entry.id to app.expansionResolver.resolveEntry(entry, allowNetwork = true)
                    }
                    filled to codes
                }
                CsvShare.share(context, name, resolved, expansionCodes)
            } finally {
                exporting.value = false
            }
        }
    }

    fun setQuantity(entry: CardEntryEntity, quantity: Int, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            app.repository.updateQuantity(entry, quantity)
            onDone()
        }
    }

    fun setCondition(entry: CardEntryEntity, condition: CardCondition) {
        viewModelScope.launch { app.repository.updateCondition(entry, condition) }
    }

    fun setLanguage(entry: CardEntryEntity, language: CardLanguage) {
        viewModelScope.launch { app.repository.updateLanguage(entry, language) }
    }

    fun setFoil(entry: CardEntryEntity, foil: Boolean) {
        viewModelScope.launch { app.repository.updateFoil(entry, foil) }
    }

    fun delete(entry: CardEntryEntity, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            app.repository.deleteCard(entry)
            onDone()
        }
    }

    suspend fun cardInCollection(id: Long): CardEntryEntity? =
        app.repository.cardInCollection(collectionId, id)

    fun editSingleCopy(
        hostId: Long,
        ownedQuantity: Int,
        language: CardLanguage,
        condition: CardCondition,
        foil: Boolean,
        quantity: Int,
        onDone: (com.scantrader.app.data.repo.SingleCopyEditResult) -> Unit,
    ) {
        viewModelScope.launch {
            onDone(
                app.repository.editSingleCopy(
                    collectionId = collectionId,
                    hostId = hostId,
                    ownedQuantity = ownedQuantity,
                    language = language,
                    condition = condition,
                    foil = foil,
                    quantity = quantity,
                ),
            )
        }
    }

    fun deleteSelected(ids: Set<Long>, onDone: (com.scantrader.app.data.repo.DeleteCardsResult) -> Unit) {
        viewModelScope.launch {
            onDone(app.repository.deleteCards(collectionId, ids))
        }
    }

    fun rename(name: String, onDone: (RenameCollection) -> Unit) {
        viewModelScope.launch { onDone(app.repository.renameCollection(collectionId, name)) }
    }

    fun setManualPrice(entry: CardEntryEntity, raw: String?, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch { onDone(app.repository.setManualPrice(entry, raw)) }
    }

    /**
     * Re-quotes the automatic EUR for this row (language / condition / foil as stored)
     * and writes it back. Manual override is left untouched.
     */
    fun refreshAutomaticPrice(entry: CardEntryEntity, onDone: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                quoteCollectionCard(entry, HashMap())
            }
            when (result) {
                com.scantrader.app.data.catalog.InventoryMarket.Result.NeedsToken ->
                    onDone("Serve il token CardTrader in Impostazioni.")
                com.scantrader.app.data.catalog.InventoryMarket.Result.Unavailable ->
                    onDone("Prezzo di mercato non trovato.")
                is com.scantrader.app.data.catalog.InventoryMarket.Result.Priced -> {
                    val decision = com.scantrader.app.data.db.MarketRefresh.applyQuote(entry, result.card)
                    if (!decision.priced) {
                        onDone("Prezzo di mercato non trovato.")
                        return@launch
                    }
                    if (decision.save) app.repository.updateCard(decision.entry)
                    onDone(null)
                }
            }
        }
    }

    /** Re-quotes every row in this collection, not the filtered list. */
    fun refreshCollectionPrices() {
        if (!priceRefreshRunning.compareAndSet(false, true)) return
        val snapshot = cards.value.toList()
        viewModelScope.launch {
            try {
                priceRefresh.value = PriceRefreshState(running = true, total = snapshot.size)
                val englishIds = HashMap<String, String?>()
                val outcome = withContext(Dispatchers.IO) {
                    com.scantrader.app.data.catalog.CollectionPriceRefresh.run(
                        cards = snapshot,
                        quote = { entry -> quoteCollectionCard(entry, englishIds) },
                        save = { updated -> app.repository.updateCard(updated) },
                        onProgress = { done, total ->
                            priceRefresh.value = priceRefresh.value.copy(
                                running = true,
                                done = done,
                                total = total,
                            )
                        },
                    )
                }
                priceRefresh.value = PriceRefreshState(
                    running = false,
                    done = outcome.total,
                    total = outcome.total,
                    message = outcome.message,
                )
            } finally {
                priceRefreshRunning.set(false)
            }
        }
    }

    /**
     * Moves the chosen copies into another local collection.
     * The tracker queue is not touched. Sent-copy counts are only retargeted
     * so a later «Manda al tracker» does not send the same copy twice.
     */
    fun moveSelected(
        destinationId: Long?,
        newCollectionName: String?,
        quantities: Map<Long, Int>,
        onDone: (com.scantrader.app.data.repo.MoveCardsResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = app.repository.moveCards(
                sourceId = collectionId,
                destinationId = destinationId,
                newCollectionName = newCollectionName,
                requests = quantities.map { (id, qty) ->
                    com.scantrader.app.data.db.CollectionMove.Request(id, qty)
                },
                mirrorId = app.tracker.mirrorId,
            )
            if (result.kind == com.scantrader.app.data.repo.MoveCardsKind.Moved) {
                for (sent in result.sent) {
                    app.tracker.noteCopiesMoved(
                        sent.sourceId,
                        sent.destinationId,
                        sent.movedCopies,
                        sent.sourceQuantityBefore,
                    )
                }
            }
            onDone(result)
        }
    }

    private suspend fun quoteCollectionCard(
        entry: CardEntryEntity,
        englishIds: MutableMap<String, String?>,
    ): com.scantrader.app.data.catalog.InventoryMarket.Result {
        val language = CardLanguage.fromCsvValue(entry.language) ?: CardLanguage.ENGLISH
        val condition = CardCondition.entries.firstOrNull { it.csvValue == entry.condition }
            ?: CardCondition.NEAR_MINT
        val blank = entry.toIdentifiedForPrice().copy(
            priceEur = null,
            priceEurFoil = null,
            priceUsd = null,
            priceUsdFoil = null,
            priceCurrency = null,
            priceSource = null,
        )
        return com.scantrader.app.data.catalog.InventoryMarket.quote(
            card = blank,
            language = language,
            condition = condition,
            foil = entry.foil,
            hasCardTraderToken = app.secrets.hasCardTraderToken(),
            cardTraderPrices = app.cardTraderPrices,
            scryfallEur = app.scryfallEur,
            englishScryfallId = { set, number ->
                val key = "${set.trim().lowercase()}|${number.trim().lowercase()}"
                if (englishIds.containsKey(key)) {
                    englishIds[key]
                } else {
                    val id = runCatching { app.scryfall.cardBySetAndNumber(set, number).id }.getOrNull()
                    englishIds[key] = id
                    id
                }
            },
            pokemon = { card, lang ->
                com.scantrader.app.data.catalog.PokemonMarket.quote(
                    tcgdexId = card.tcgdexId,
                    setCode = card.setCode,
                    collectorNumber = card.collectorNumber,
                    language = lang,
                    load = { code, id -> app.tcgdexLive.freshCard(code, id) },
                )
            },
            onePieceBlueprint = { card -> app.cardTraderPrices.onePieceBlueprintId(card) },
        )
    }

    companion object {
        fun factory(app: ScanTraderApp, id: Long) = factoryOf { CollectionViewModel(app, id) }
    }
}

private fun CardEntryEntity.toIdentifiedForPrice(): IdentifiedCard = IdentifiedCard(
    game = game,
    name = name,
    setCode = setCode,
    setName = setName,
    collectorNumber = collectorNumber,
    scryfallId = scryfallId,
    tcgdexId = tcgdexId,
    tcgplayerId = tcgplayerId,
    imageUrl = imageUrl,
    priceEur = priceEur,
    priceEurFoil = priceEurFoil,
    priceUsd = priceUsd,
    priceUsdFoil = priceUsdFoil,
    priceCurrency = priceCurrency,
    priceSource = priceSource,
    catalogName = catalogName,
    catalogScryfallId = catalogScryfallId,
)

data class PriceRefreshState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val message: String? = null,
)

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
        com.scantrader.app.scan.ScanDebug.diagnosticLogs = enabled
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

    fun importPokemonPack(uri: android.net.Uri) {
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

    val backupMessage = MutableStateFlow<String?>(null)
    val pendingBackup = MutableStateFlow<com.scantrader.app.data.export.CollectionBackup?>(null)
    val backupBusy = MutableStateFlow(false)

    fun clearBackupMessage() {
        backupMessage.value = null
    }

    fun dismissPendingBackup() {
        pendingBackup.value = null
    }

    fun exportCollectionsBackup(context: android.content.Context) {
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
                    com.scantrader.app.data.export.CollectionBackupIO.share(context, backup)
                }
                backupMessage.value = "Backup pronto · ${backup.collections.size} collezioni"
            } catch (t: Throwable) {
                backupMessage.value = t.message ?: "Esportazione non riuscita."
            } finally {
                backupBusy.value = false
            }
        }
    }

    fun prepareCollectionsImport(context: android.content.Context, uri: android.net.Uri) {
        if (backupBusy.value) return
        viewModelScope.launch {
            backupBusy.value = true
            try {
                val backup = withContext(Dispatchers.IO) {
                    com.scantrader.app.data.export.CollectionBackupIO.read(context, uri)
                }
                if (backup.collections.isEmpty()) {
                    backupMessage.value = "Il backup non contiene collezioni."
                    pendingBackup.value = null
                } else {
                    pendingBackup.value = backup
                }
            } catch (t: Throwable) {
                pendingBackup.value = null
                backupMessage.value = com.scantrader.app.data.export.CollectionBackup.importUserMessage(t)
            } finally {
                backupBusy.value = false
            }
        }
    }

    fun confirmCollectionsImport(mode: com.scantrader.app.data.export.CollectionImportMode) {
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
                backupMessage.value = com.scantrader.app.data.export.CollectionBackup.importUserMessage(t)
            } finally {
                backupBusy.value = false
            }
        }
    }

    companion object {
        fun factory(app: ScanTraderApp) = factoryOf { SettingsViewModel(app) }
    }
}

class ScanViewModel(private val app: ScanTraderApp) : ViewModel() {
    val processing = MutableStateFlow(false)
    val game = MutableStateFlow(app.scanSession.game)
    val defaults: StateFlow<ScanDefaults> =
        app.prefs.defaults.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ScanDefaults(CardLanguage.ENGLISH, CardCondition.NEAR_MINT),
        )
    val autoScan = MutableStateFlow(app.scanSession.autoScan)
    val autoStatus = MutableStateFlow<String?>(null)
    val lastSaved = app.scanSession.lastSaved
    val framedCard = app.scanSession.framedCard
    val mtgPackState = app.neuralPack.mtgState
    val torchOn = MutableStateFlow(app.scanSession.torchOn)
    val lightIntensity = MutableStateFlow(app.scanSession.lightIntensity)
    val zoomRatio = MutableStateFlow(app.scanSession.zoomRatio)
    val cameraId = MutableStateFlow(app.scanSession.cameraId)
    val lensKey = MutableStateFlow(app.scanSession.lensKey)
    val guideViewWidth = MutableStateFlow(app.scanSession.guideViewWidth)
    val guideViewHeight = MutableStateFlow(app.scanSession.guideViewHeight)
    private var hardware: List<BackCamera> = CameraDevices.backCameras(app)
    private var zoomRangeLive: Boolean = false
    val lensOptions = MutableStateFlow(LensCatalog.optionsFor(hardware))

    @Volatile
    private var lastAutoAttemptMs: Long = 0

    /**
     * Identity of the card on the confirm overlay. Released when that overlay
     * closes and when the parsed name or collector changes.
     */
    private val acceptedLock = AcceptedCandidateLock(clearFramesNeeded = SAME_CARD_CLEAR_FRAMES)
    /** Confirm overlay should close: the card in frame is not the one on screen. */
    private val cardChangedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val cardChanged: SharedFlow<Unit> = cardChangedEvents.asSharedFlow()
    private val duplicateGuard = AutosaveDuplicateGuard()
    private val consecutiveGuard = ConsecutivePrintingGuard()
    /** Shutter capture in flight. Auto frames must not accept or autosave until the sheet closes. */
    private val manualCapture = AtomicBoolean(false)
    private var autoFrameJob: kotlinx.coroutines.Job? = null
    private var manualSheetLogged = false
    val manualShotBusy = MutableStateFlow(false)

    /** Set when this frame's match is the printing we just accepted. */
    @Volatile
    private var repeatPrinting: Boolean = false

    /** Set when this frame saw a different card and did not accept it. */
    @Volatile
    private var dismissConfirm: Boolean = false

    private val lastAcceptedCardKey: String?
        get() = acceptedLock.key

    private val autoBusy = AtomicBoolean(false)
    private val autoFrames = com.scantrader.app.scan.AutoFrameCoordinator()
    private var inFlightLuma: IntArray? = null
    private val autoHitPending = AtomicBoolean(false)
    private val catalogDebounce = CatalogQueryDebounce()
    private val rejectedSets = RejectedSetCodes()
    private val stableTop = StableTopAccept()
    /** Ultimo codice con piu' versioni gia' aperto in conferma dall'autoscan (non si riapre finche' non cambia carta). */
    private var lastVariantKey: String? = null
    private val speculativeCatalog = SpeculativeCatalog()
    private val speculativeInFlight = AtomicBoolean(false)

    @Volatile
    private var speculativeDeferred: Deferred<List<IdentifiedCard>>? = null

    private var lastLuma: IntArray? = null
    private var lastLumaAtMs: Long = 0L
    /** Luma of the printing we just refused to save again. OCR stays paused while it matches. */
    private var heldPrintingLuma: IntArray? = null
    private var autoHold = AutoHold.NONE

    private var zoomPersistJob: kotlinx.coroutines.Job? = null
    private var zoomLockJob: kotlinx.coroutines.Job? = null
    private var zoomLockGen: Int = 0

    /** While set, pinch and zoom-state callbacks must not overwrite a lens preset. */
    @Volatile
    private var programmaticZoom: Float? = null

    /**
     * True from the moment a rebind starts until the camera reports the stored
     * ratio. Default 1× callbacks in that window are not a user pinch.
     */
    @Volatile
    private var zoomRestoreArmed: Boolean = false

    /**
     * Set when leaving the scanner for confirm, before CameraX can report the
     * unbind zoom. Cleared only once the stored ratio is observed again.
     */
    @Volatile
    private var zoomWritesHeld: Boolean = false

    /** Set once prefs or a user zoom/lens choice have defined the framing. */
    @Volatile
    private var framingEstablished: Boolean = false

    private val userPickedLens = AtomicBoolean(false)
    private val zoomTouched = AtomicBoolean(false)

    init {
        app.catalogUpdates.activatePending()
        viewModelScope.launch {
            val defaults = app.prefs.currentDefaults()
            if (!userPickedLens.get() && !zoomTouched.get()) {
                val resolved = LensCatalog.resolve(
                    lensOptions.value,
                    defaults.lensKey ?: app.scanSession.lensKey,
                    defaults.cameraId ?: app.scanSession.cameraId,
                )
                if (resolved != null) {
                    if (resolved.kind != LensKind.ZOOM && defaults.zoomRatio > 0f) {
                        zoomRatio.value = defaults.zoomRatio
                        app.scanSession.zoomRatio = defaults.zoomRatio
                    }
                    applyLens(resolved, fromUser = false)
                }
            }
            framingEstablished = true
        }
    }

    /**
     * Call once when the scan screen is composed again. The ViewModel and the
     * session already hold the lens and zoom; this only blocks the post-bind
     * 1× report from replacing them.
     */
    fun armZoomRestore() {
        if (!framingEstablished) return
        val ratio = ZoomFraming.clamp(app.scanSession.zoomRatio, min = Float.NaN, max = Float.NaN) ?: return
        zoomRatio.value = ratio
        val lens = app.scanSession.lensKey
        if (lensKey.value != lens) lensKey.value = lens
        if (cameraId.value != app.scanSession.cameraId) cameraId.value = app.scanSession.cameraId
        // Cancel a lens-lock timer so it cannot drop the restore guard.
        // Do not start a timeout: a late 1× must not replace the session zoom.
        zoomLockGen++
        zoomLockJob?.cancel()
        zoomRestoreArmed = true
        zoomWritesHeld = true
        programmaticZoom = ratio
    }

    fun isZoomRestoreArmed(): Boolean = zoomRestoreArmed

    fun isFramingHeld(): Boolean = zoomWritesHeld || zoomRestoreArmed

    /** Confirm is covering the scanner. Ignore zoom reports until we restore. */
    fun holdFraming() {
        zoomWritesHeld = true
    }

    /** Stored ratio was observed after CameraControl and zoomState were ready. */
    fun onZoomRestoreSettled() {
        zoomRestoreArmed = false
        zoomWritesHeld = false
        programmaticZoom = null
    }

    /** Shown once per scan visit when the camera buffer was not cropped to the preview. */
    val cropGuideWarning = MutableStateFlow(false)

    fun noteAnalysisCrop(cropApplied: Boolean) {
        if (cropApplied || cropGuideWarning.value) return
        cropGuideWarning.value = true
    }

    /** First real scanner layout. Later sizes must not move the guide. */
    fun lockGuideViewport(width: Float, height: Float) {
        if (width <= 1f || height <= 1f) return
        if (app.scanSession.guideViewWidth > 1f && app.scanSession.guideViewHeight > 1f) return
        app.scanSession.guideViewWidth = width
        app.scanSession.guideViewHeight = height
        guideViewWidth.value = width
        guideViewHeight.value = height
    }

    val hasCardTraderToken = MutableStateFlow(app.secrets.hasCardTraderToken())

    fun refreshCardTraderToken() {
        hasCardTraderToken.value = app.secrets.hasCardTraderToken()
    }

    fun setGame(value: Game) {
        game.value = value
        app.scanSession.game = value
        // One Piece, Dragon Ball, Yu-Gi-Oh!, Union Arena: galleria visiva in background (resta sul telefono)
        if (value in app.ctGames && com.scantrader.app.BuildConfig.CT_GALLERY_URL.isNotBlank()) {
            viewModelScope.launch { app.neuralPack.ensureCtGallery(value, com.scantrader.app.BuildConfig.CT_GALLERY_URL) }
        } else {
            // Only the chosen game's gallery stays in memory; the others are dropped.
            viewModelScope.launch { app.neuralPack.useOnly(value) }
        }
    }

    /** Game the user already confirmed for this scan visit. Survives confirm. */
    val isGameChosen: Boolean get() = app.scanSession.gameChosen

    fun chooseGame(value: Game) {
        setGame(value)
        app.scanSession.gameChosen = true
    }

    override fun onCleared() {
        // Leaving the scan destination (not a trip to confirm) asks for the game again.
        app.scanSession.gameChosen = false
        super.onCleared()
    }

    fun selectLens(option: LensOption) {
        applyLens(option, fromUser = true)
    }

    fun currentLensOption(): LensOption? =
        lensOptions.value.firstOrNull { it.key == lensKey.value }

    fun refreshHardware() {
        val fresh = CameraDevices.backCameras(app)
        if (fresh.isEmpty()) return
        hardware = if (
            zoomRangeLive &&
            hardware.size == 1 &&
            fresh.size == 1 &&
            hardware[0].id == fresh[0].id
        ) {
            listOf(
                fresh[0].copy(
                    minZoomRatio = hardware[0].minZoomRatio,
                    maxZoomRatio = hardware[0].maxZoomRatio,
                ),
            )
        } else {
            fresh
        }
        republishLenses()
    }

    /** Live CameraX range. Used when a single logical camera supplies the presets. */
    fun updateZoomRange(min: Float, max: Float) {
        if (hardware.size != 1) return
        if (!min.isFinite() || !max.isFinite() || min <= 0f || max < min) return
        val cam = hardware[0]
        if (kotlin.math.abs(cam.minZoomRatio - min) < 0.02f &&
            kotlin.math.abs(cam.maxZoomRatio - max) < 0.02f
        ) {
            return
        }
        hardware = listOf(cam.copy(minZoomRatio = min, maxZoomRatio = max))
        zoomRangeLive = true
        republishLenses()
    }

    fun onObservedZoom(reported: Float) {
        if (!reported.isFinite() || reported <= 0f) return
        val stored = programmaticZoom ?: zoomRatio.value
        if (!ZoomFraming.acceptReportedZoom(stored, reported, restorePending = isFramingHeld())) {
            return
        }
        if (isFramingHeld()) {
            onZoomRestoreSettled()
            return
        }
        val pending = programmaticZoom
        if (pending != null) {
            if (ZoomFraming.matches(reported, pending)) programmaticZoom = null
            return
        }
        setZoomRatio(reported)
    }

    /** Pause/dispose path. Ignores the 1× jump CameraX emits while unbinding. */
    fun persistCameraZoom(reported: Float) {
        if (isFramingHeld()) return
        if (!ZoomFraming.acceptReportedZoom(zoomRatio.value, reported, restorePending = false)) return
        onObservedZoom(reported)
    }

    fun noteZoomClamped(requested: Float, applied: Float) {
        if (programmaticZoom == null) return
        if (!applied.isFinite() || applied <= 0f) return
        if (kotlin.math.abs(requested - applied) < 0.01f) return
        programmaticZoom = applied
        if (kotlin.math.abs(zoomRatio.value - applied) >= 0.01f) {
            zoomRatio.value = applied
            app.scanSession.zoomRatio = applied
        }
    }

    private fun republishLenses() {
        val opts = LensCatalog.optionsFor(hardware)
        lensOptions.value = opts
        val key = lensKey.value
        if (!key.isNullOrBlank() && opts.none { it.key == key }) {
            val fallback = LensCatalog.resolve(opts, null, null) ?: return
            applyLens(fallback, fromUser = false)
        }
    }

    private fun applyLens(option: LensOption, fromUser: Boolean) {
        if (fromUser) {
            userPickedLens.set(true)
            framingEstablished = true
        }
        val zoom = when (option.kind) {
            LensKind.ZOOM -> option.zoomRatio
            LensKind.CAMERA -> if (fromUser) 1f else null
            LensKind.AUTOMATIC -> null
        }
        if (zoom != null) lockZoom(zoom)
        cameraId.value = option.cameraId
        app.scanSession.cameraId = option.cameraId
        lensKey.value = option.key
        app.scanSession.lensKey = option.key
        zoomPersistJob?.cancel()
        viewModelScope.launch { app.prefs.setLensChoice(option.key, option.cameraId, zoom) }
    }

    private fun lockZoom(target: Float) {
        zoomRestoreArmed = false
        zoomWritesHeld = false
        programmaticZoom = target
        zoomRatio.value = target
        app.scanSession.zoomRatio = target
        framingEstablished = true
        val gen = ++zoomLockGen
        zoomLockJob?.cancel()
        zoomLockJob = viewModelScope.launch {
            kotlinx.coroutines.delay(1_500)
            if (gen == zoomLockGen) programmaticZoom = null
        }
    }

    fun setAutoSaveConfidencePercent(percent: Int) {
        viewModelScope.launch { app.prefs.setAutoSaveConfidencePercent(percent) }
    }

    fun setLastCardBarCollapsed(collapsed: Boolean) {
        viewModelScope.launch { app.prefs.setLastCardBarCollapsed(collapsed) }
    }

    /**
     * Same flag as Impostazioni scan ([ScanSession.autoScan]), kept for the next visit.
     * With a confirmation open, only the flag changes: the current card keeps its mode
     * and the analyzer picks the new value up after that sheet closes.
     */
    fun setAutoScan(value: Boolean, confirmOpen: Boolean = false) {
        autoScan.value = value
        app.scanSession.autoScan = value
        if (confirmOpen) return
        autoHitPending.set(false)
        autoBusy.set(false)
        lastAutoAttemptMs = 0
        clearSameCardLock()
        autoStatus.value = if (value) "Inquadra la carta…" else null
    }

    fun setTorchOn(value: Boolean) {
        torchOn.value = value
        app.scanSession.torchOn = value
    }

    fun setLightIntensity(value: Float) {
        lightIntensity.value = value
        app.scanSession.lightIntensity = value
    }

    fun setZoomRatio(value: Float) {
        if (!value.isFinite() || value <= 0f) return
        framingEstablished = true
        zoomTouched.set(true)
        if (kotlin.math.abs(zoomRatio.value - value) < 0.01f) return
        zoomRatio.value = value
        app.scanSession.zoomRatio = value
        // Debounce DataStore writes during pinch-zoom.
        zoomPersistJob?.cancel()
        zoomPersistJob = viewModelScope.launch {
            kotlinx.coroutines.delay(200)
            app.prefs.setZoomRatio(value)
        }
    }

    fun resumeScanning() {
        autoHitPending.set(false)
        autoBusy.set(false)
        val closed = acceptedLock.snapshot
        duplicateGuard.onOverlayClosed(closed?.key, closed?.name)
        acceptedLock.clear()
        cancelSpeculative()
        catalogDebounce.reset()
        rejectedSets.clear()
        stableTop.reset()
        if (autoScan.value) {
            autoStatus.value = if (duplicateGuard.holdingSameCard()) {
                "Metti un’altra carta…"
            } else {
                "Inquadra la carta…"
            }
        }
    }

    fun setTargetCollection(id: Long?) {
        app.scanSession.targetCollectionId = id
    }

    fun setScannerInUse(inUse: Boolean) {
        app.catalogUpdates.setScannerInUse(inUse)
    }

    /**
     * Pause auto-scan for a shutter press. Returns false when a manual shot is already running.
     * The in-flight auto frame is cancelled and must not publish. Auto frames stay paused
     * until [endManualCapture], which runs when the confirmation sheet closes.
     */
    fun beginManualCapture(): Boolean {
        synchronized(manualCapture) {
            if (manualCapture.get()) return false
            manualCapture.set(true)
            autoHitPending.set(false)
        }
        autoFrameJob?.cancel()
        autoFrameJob = null
        autoFrames.noteSceneChanged(FrameGate.MOTION_MAX + 1.0)
        autoBusy.set(false)
        cancelSpeculative()
        app.scanSession.ocrGeneration++
        app.scanSession.rulesPending = false
        manualSheetLogged = false
        manualShotBusy.value = true
        return true
    }

    fun isManualCaptureInFlight(): Boolean = manualCapture.get()

    /** Confirmation is on screen. Stop the button ring; keep auto-scan paused. */
    fun onManualSheetShown() {
        manualShotBusy.value = false
        if (manualCapture.get() && !manualSheetLogged) {
            manualSheetLogged = true
            com.scantrader.app.scan.ScanDebug.d("manual: confirm shown")
        }
    }

    /** Resume auto-scan. True when this close ended a manual shot. */
    fun endManualCapture(): Boolean {
        val wasManual = manualCapture.getAndSet(false)
        manualShotBusy.value = false
        manualSheetLogged = false
        return wasManual
    }

    /** This confirmation must not autosave, even when the auto-scan switch is on. */
    fun noteManualConfirm() {
        app.scanSession.manualConfirm = true
    }

    fun canAcceptAutoFrame(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!com.scantrader.app.scan.ManualShutter.allowAutoFrame(autoScan.value, manualCapture.get())) return false
        if (autoHitPending.get()) return false
        // The catalog job outlives the frame that started it, so the next OCR can overlap it.
        if (speculativeInFlight.get()) return true
        val wasBusy = autoFrames.busy
        if (!autoFrames.canAccept(nowMs)) return false
        if (wasBusy) processing.value = false
        autoBusy.set(false)
        return nowMs - lastAutoAttemptMs >= AUTO_COOLDOWN_MS
    }

    fun isAutoAnalysisBusy(): Boolean = autoFrames.busy

    /**
     * While a frame is in flight, a real scene change drops that generation
     * so its late catalog result cannot be saved as the new card.
     */
    fun noteBusyFrame(bitmap: android.graphics.Bitmap) {
        if (!autoFrames.busy) return
        val luma = runCatching { FrameGate.sampleLuma(bitmap) }.getOrNull() ?: return
        val baseline = inFlightLuma
        val motion = if (baseline != null && baseline.size == luma.size) {
            FrameGate.motionMeanAbs(baseline, luma)
        } else {
            null
        }
        if (autoFrames.noteSceneChanged(motion)) {
            autoBusy.set(false)
            processing.value = false
            com.scantrader.app.scan.ScanDebug.d("auto frame changed gen=${autoFrames.generation}")
        }
    }

    fun processBitmap(
        bitmap: android.graphics.Bitmap,
        onDone: (ok: Boolean) -> Unit,
    ) {
        if (!manualCapture.get()) beginManualCapture()
        viewModelScope.launch {
            processing.value = true
            autoStatus.value = null
            try {
                // Manual path: requireMatch is false, so the consecutive-printing
                // and autosave duplicate guards are not updated.
                analyze(bitmap, requireMatch = false)
                val name = app.scanSession.candidates.firstOrNull()?.name
                com.scantrader.app.scan.ScanDebug.d("manual: result ${name ?: "null"}")
                noteManualConfirm()
                onDone(true)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                com.scantrader.app.scan.ScanDebug.d("manual: result null")
                noteManualConfirm()
                app.scanSession.errorMessage = com.scantrader.app.scan.ScanErrors.message(t)
                onDone(true)
            } finally {
                processing.value = false
            }
        }
    }

    fun processAutoFrame(
        bitmap: android.graphics.Bitmap,
        onHit: () -> Unit,
    ) {
        val now = System.currentTimeMillis()
        if (!canAcceptAutoFrame(now)) return
        val generation = autoFrames.start(now)
        autoBusy.set(true)
        inFlightLuma = runCatching { FrameGate.sampleLuma(bitmap) }.getOrNull()
        val job = viewModelScope.launch {
            if (manualCapture.get()) {
                autoFrames.finish(generation)
                autoBusy.set(false)
                return@launch
            }
            processing.value = true
            autoStatus.value = "Analisi in corso…"
            var settled = false
            try {
                autoHold = AutoHold.NONE
                repeatPrinting = false
                val matched = analyze(bitmap, requireMatch = true, generation = generation)
                if (!autoFrames.finish(generation)) return@launch
                settled = true
                val dismiss = dismissConfirm
                dismissConfirm = false
                if (manualCapture.get()) return@launch
                if (!matched && dismiss) {
                    cardChangedEvents.tryEmit(Unit)
                    autoStatus.value = "Analisi in corso…"
                }
                if (matched) {
                    app.scanSession.manualConfirm = false
                    autoHitPending.set(true)
                    autoStatus.value = "Carta trovata"
                    onHit()
                } else if (app.scanSession.errorMessage?.contains("token API") == true) {
                    autoStatus.value = app.scanSession.errorMessage
                } else when (autoHold) {
                    AutoHold.BUSY -> autoStatus.value = "Scryfall occupato, riprovo…"
                    AutoHold.SPECULATIVE -> autoStatus.value = "Analisi in corso…"
                    AutoHold.UNSTABLE -> autoStatus.value = if (repeatPrinting || duplicateGuard.holdingSameCard() || lastAcceptedCardKey != null) {
                        "Metti un’altra carta…"
                    } else {
                        "Inquadra la carta…"
                    }
                    AutoHold.NONE -> autoStatus.value = if (repeatPrinting || duplicateGuard.holdingSameCard() || lastAcceptedCardKey != null) {
                        "Metti un’altra carta…"
                    } else {
                        "Inquadra meglio…"
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                autoStatus.value = if (lastAcceptedCardKey != null) {
                    "Metti un’altra carta…"
                } else {
                    "Inquadra meglio…"
                }
            } finally {
                if (!settled && autoFrames.isCurrent(generation)) autoFrames.finish(generation)
                if (autoFrames.generation == generation) {
                    // Cooldown from end of analysis so long OCR doesn't stack extra wait.
                    lastAutoAttemptMs = System.currentTimeMillis()
                    processing.value = false
                    if (!autoHitPending.get()) {
                        autoBusy.set(false)
                    }
                }
            }
        }
        autoFrameJob = job
        if (manualCapture.get()) job.cancel()
    }

    private suspend fun analyze(
        bitmap: android.graphics.Bitmap,
        requireMatch: Boolean,
        generation: Int = autoFrames.generation,
    ): Boolean {
        app.scanSession.game = game.value
        val autoMode = requireMatch
        return withContext(Dispatchers.IO) {
            dismissConfirm = false
            val t0 = System.currentTimeMillis()
            val shot = com.scantrader.app.scan.ShotClock()
            var earlyRank: Deferred<List<Pair<String, Float>>>? = null
            var galleryHydrate: kotlinx.coroutines.Job? = null
            // Manual stills: photo, crops and the 180° copy are freed when the scan ends.
            val lease = if (autoMode) {
                null
            } else {
                com.scantrader.app.scan.ScanBitmapLease<android.graphics.Bitmap> {
                    if (!it.isRecycled) it.recycle()
                }
            }
            try {
            com.scantrader.app.scan.ScanDebug.d(
                "analyze start game=${game.value} requireMatch=$requireMatch " +
                    "bitmap=${bitmap.width}x${bitmap.height} " +
                    "neuralMtg=${app.neuralPack.isInstalled(Game.MTG)} " +
                    "neuralPkm=${app.neuralPack.isInstalled(Game.POKEMON)}",
            )
            val oriented = com.scantrader.app.scan.CameraBitmaps.ensurePortrait(bitmap)
            if (oriented.width != bitmap.width || oriented.height != bitmap.height) {
                com.scantrader.app.scan.ScanDebug.d(
                    "portrait ${bitmap.width}x${bitmap.height} -> ${oriented.width}x${oriented.height}",
                )
            }
            var croppedFull = com.scantrader.app.scan.CardFrameGeometry.cropToGuide(
                oriented,
                viewWidth = app.scanSession.guideViewWidth,
                viewHeight = app.scanSession.guideViewHeight,
            )
            lease?.track(bitmap, oriented, croppedFull)
            if (autoMode && pauseSamePrinting(croppedFull)) {
                return@withContext false
            }
            if (autoMode && skipUnstableFrame(croppedFull, t0)) {
                return@withContext false
            }
            if (app.neuralPack.isInstalled(game.value)) {
                com.scantrader.app.scan.ScanDebug.d("gallery started with ocr")
                earlyRank = viewModelScope.async(Dispatchers.Default) {
                    rankGuideOrEmpty(oriented, shot)
                }
            }
            val isMtg = game.value == Game.MTG
            val isPokemon = game.value == Game.POKEMON
            // One Piece, Dragon Ball, Yu-Gi-Oh!, Union Arena: l'angolo del codice a piena risoluzione,
            // letto al posto della fascia in basso a destra dei Pokémon vecchi
            val ctCorner = com.scantrader.app.scan.CardFrameGeometry.ctCodeStrip(croppedFull, game.value)
            val readRight = isPokemon || ctCorner != null
            // Bottom strips stay at 480. The title strip keeps enough pixels for a long name.
            fun scaled(full: android.graphics.Bitmap): Pair<android.graphics.Bitmap, android.graphics.Bitmap> {
                val bottomCap = if (autoMode) AUTO_STRIP_MAX_SIDE else MANUAL_OCR_MAX_SIDE
                val titleCap = if (!autoMode) {
                    bottomCap
                } else {
                    com.scantrader.app.scan.CardOrientation.titleMaxSide(
                        width = full.width,
                        height = full.height,
                        floor = AUTO_STRIP_MAX_SIDE,
                        ceiling = AUTO_TITLE_MAX_SIDE,
                        titleHeightFraction = if (isMtg) 0.14f else 0.22f,
                        minTitlePx = 96,
                    )
                }
                val bottom = downscaleForOcr(full, bottomCap)
                val title = if (titleCap == bottomCap) bottom else downscaleForOcr(full, titleCap)
                return bottom to title
            }
            var (cropped, titleCard) = scaled(croppedFull)
            lease?.track(cropped, titleCard)
            com.scantrader.app.scan.ScanDebug.d(
                "crop ${cropped.width}x${cropped.height} title ${titleCard.width}x${titleCard.height} " +
                    "from ${oriented.width}x${oriented.height}" +
                    if (cropped !== croppedFull || titleCard !== croppedFull) " (downscaled)" else "",
            )
            val tOcr0 = System.currentTimeMillis()
            // Parallel OCR: title + bottom corners. The full card is always read
            // on the fast path too: the 22% title retry only fills the name.
            val (topNameText, bottomLeft, text, bottomFull, bottomRight, bottomEdge) =
                coroutineScope {
                    // Auto: skip 2.5× enhance on first pass; manual keeps enhance for tiny type.
                    val enhanceFirst = !autoMode
                    val topJob = async {
                        runCatching {
                            app.ocr.recognize(
                                com.scantrader.app.scan.CardFrameGeometry.topNameStrip(titleCard, mtg = isMtg),
                                enhance = enhanceFirst,
                            )
                        }.getOrDefault("")
                    }
                    val blJob = async {
                        runCatching {
                            val strip = if (isMtg) {
                                com.scantrader.app.scan.CardFrameGeometry.bottomBandStrip(cropped)
                            } else {
                                com.scantrader.app.scan.CardFrameGeometry.bottomLeftStrip(cropped)
                            }
                            app.ocr.recognize(strip, enhance = enhanceFirst)
                        }.getOrDefault("")
                    }
                    // Vintage Pokémon prints the collector on the bottom-right. Read it with the title.
                    val brJob = async {
                        if (ctCorner != null) {
                            runCatching { app.ocr.recognize(ctCorner, enhance = true, enhanceScale = 4f) }.getOrDefault("")
                        } else if (!readRight || (!autoMode && isPokemon)) {
                            ""
                        } else {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.bottomRightStrip(cropped),
                                )
                            }.getOrDefault("")
                        }
                    }
                    var top = topJob.await()
                    // Auto skips enhance. A 14% strip then often returns nothing
                    // (topChars=0) while the title sits just under the border.
                    if (isMtg && top.isBlank()) {
                        val retry = runCatching {
                            app.ocr.recognize(
                                com.scantrader.app.scan.CardFrameGeometry.topNameStrip(
                                    titleCard,
                                    mtg = true,
                                    heightFraction = 0.22f,
                                ),
                                enhance = true,
                            )
                        }.getOrDefault("")
                        if (retry.isNotBlank()) {
                            top = retry
                            com.scantrader.app.scan.ScanDebug.d(
                                "OCR title retry chars=${top.length} (name only, full text kept)",
                            )
                        }
                    }
                    var bl = blJob.await()
                    var br = brJob.await()
                    var edge = ""
                    fun bottomSoFar(): String =
                        listOf(edge, br, bl).filter { it.isNotBlank() }.joinToString("\n")
                    var quick = com.scantrader.app.scan.OcrParser.parse(
                        rawText = top,
                        game = game.value,
                        bottomPriorityText = bottomSoFar(),
                        namePriorityText = top,
                    )
                    // Auto: enhanced corners only while the collector is still missing.
                    if (autoMode && quick.collectorNumber.isNullOrBlank()) {
                        val eblJob = async {
                            runCatching {
                                val strip = if (isMtg) {
                                    com.scantrader.app.scan.CardFrameGeometry.bottomBandStrip(cropped)
                                } else {
                                    com.scantrader.app.scan.CardFrameGeometry.bottomLeftStrip(cropped)
                                }
                                app.ocr.recognize(strip, enhance = true)
                            }.getOrDefault(bl)
                        }
                        val ebrJob = async {
                            if (!readRight || ctCorner != null) {
                                "" // l'angolo del codice e' gia' letto ingrandito
                            } else {
                                runCatching {
                                    app.ocr.recognize(
                                        com.scantrader.app.scan.CardFrameGeometry.bottomRightStrip(cropped),
                                        enhance = true,
                                    )
                                }.getOrDefault(br)
                            }
                        }
                        val edgeJob = async {
                            if (!isPokemon) {
                                ""
                            } else {
                                runCatching {
                                    app.ocr.recognize(
                                        com.scantrader.app.scan.CardFrameGeometry.bottomEdgeStrip(cropped),
                                        enhance = true,
                                    )
                                }.getOrDefault("")
                            }
                        }
                        val enhancedBl = eblJob.await()
                        val enhancedBr = ebrJob.await()
                        val enhancedEdge = edgeJob.await()
                        if (enhancedBl.isNotBlank()) bl = enhancedBl
                        if (enhancedBr.isNotBlank()) br = enhancedBr
                        if (enhancedEdge.isNotBlank()) edge = enhancedEdge
                        quick = com.scantrader.app.scan.OcrParser.parse(
                            rawText = top,
                            game = game.value,
                            bottomPriorityText = bottomSoFar(),
                            namePriorityText = top,
                        )
                    }
                    // Collector line in the title band: rotation put the card's bottom at the top.
                    if (com.scantrader.app.scan.CardOrientation.regionMappingOff(top, quick.nameGuess)) {
                        com.scantrader.app.scan.ScanDebug.d("OCR region map off, rotate 180 and reread")
                        val flippedFull = com.scantrader.app.scan.CameraBitmaps.rotateDegrees(
                            croppedFull,
                            180,
                            recycleSource = false,
                        )
                        val (flippedBottom, flippedTitle) = scaled(flippedFull)
                        lease?.track(flippedFull, flippedBottom, flippedTitle)
                        val newTop = runCatching {
                            app.ocr.recognize(
                                com.scantrader.app.scan.CardFrameGeometry.topNameStrip(
                                    flippedTitle,
                                    mtg = isMtg,
                                ),
                                enhance = enhanceFirst,
                            )
                        }.getOrDefault("")
                        val newBl = runCatching {
                            val strip = if (isMtg) {
                                com.scantrader.app.scan.CardFrameGeometry.bottomBandStrip(flippedBottom)
                            } else {
                                com.scantrader.app.scan.CardFrameGeometry.bottomLeftStrip(flippedBottom)
                            }
                            app.ocr.recognize(strip, enhance = enhanceFirst)
                        }.getOrDefault("")
                        val retry = com.scantrader.app.scan.OcrParser.parse(
                            rawText = newTop,
                            game = game.value,
                            bottomPriorityText = newBl,
                            namePriorityText = newTop,
                        )
                        if (com.scantrader.app.scan.CardOrientation.rotatedPassWins(
                                quick.nameGuess,
                                retry.nameGuess,
                            )
                        ) {
                            croppedFull = flippedFull
                            cropped = flippedBottom
                            titleCard = flippedTitle
                            if (newTop.isNotBlank()) top = newTop
                            if (newBl.isNotBlank()) bl = newBl
                            quick = retry
                            com.scantrader.app.scan.ScanDebug.d(
                                "OCR region map kept rot180 name=${retry.nameGuess}",
                            )
                        }
                    }
                    val stripText = listOf(top, bl, br, edge).filter { it.isNotBlank() }.joinToString("\n")
                    val trainerLayout = isPokemon &&
                        com.scantrader.app.scan.OcrParser.looksLikeTrainerLayout(stripText)
                    val weakTitle = !quick.nameGuess.isNullOrBlank() &&
                        com.scantrader.app.scan.CardOrientation.implausibleTitle(quick.nameGuess)
                    val mappingOff = com.scantrader.app.scan.CardOrientation.regionMappingOff(
                        top,
                        quick.nameGuess,
                    )
                    val identityReady = !weakTitle && !mappingOff &&
                        com.scantrader.app.scan.OcrParser.identityReadyForFastPath(
                            quick,
                            stripText,
                        )
                    val quickId = catalogIdentity(quick)
                    val nameAndCnStable = autoMode && !weakTitle && !mappingOff &&
                        !quick.nameGuess.isNullOrBlank() &&
                        !quick.collectorNumber.isNullOrBlank() &&
                        catalogDebounce.seenThisBefore(quickId)
                    val stripsEnough = autoMode && !weakTitle && !mappingOff &&
                        !quick.collectorNumber.isNullOrBlank() &&
                        (
                            !quick.nameGuess.isNullOrBlank() ||
                                quick.setCardCount != null ||
                                !quick.setCode.isNullOrBlank()
                            )
                    if (autoMode && top.isBlank() && bl.isBlank() && br.isBlank() && edge.isBlank()) {
                        com.scantrader.app.scan.ScanDebug.d("OCR early-abort empty strips")
                        HexOcrBundle(top, bl, "", "", br, edge)
                    } else if (trainerLayout && autoMode) {
                        // Rules text is read after the match so it does not sit on the critical path.
                        val titleJob = async {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.trainerTitleStrip(cropped),
                                    enhance = true,
                                )
                            }.getOrDefault(top)
                        }
                        val bottomJob = async {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.trainerBottomLeftStrip(cropped),
                                    enhance = true,
                                )
                            }.getOrDefault(bl)
                        }
                        val titleText = titleJob.await().ifBlank { top }
                        val bottomText = bottomJob.await().ifBlank { bl }
                        com.scantrader.app.scan.ScanDebug.d("OCR trainer layout title+bottom (rules deferred)")
                        HexOcrBundle(
                            top = titleText,
                            bl = bottomText,
                            text = titleText,
                            bottomFull = bottomText,
                            bottomRight = br,
                            bottomEdge = edge,
                        )
                    } else if (trainerLayout) {
                        val titleJob = async {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.trainerTitleStrip(cropped),
                                    enhance = true,
                                )
                            }.getOrDefault(top)
                        }
                        val rulesJob = async {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.trainerRulesStrip(cropped),
                                )
                            }.getOrDefault("")
                        }
                        val bottomJob = async {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.trainerBottomLeftStrip(cropped),
                                    enhance = true,
                                )
                            }.getOrDefault(bl)
                        }
                        val titleText = titleJob.await().ifBlank { top }
                        val rulesText = rulesJob.await()
                        val bottomText = bottomJob.await().ifBlank { bl }
                        com.scantrader.app.scan.ScanDebug.d("OCR trainer layout title+rules+bottom")
                        HexOcrBundle(
                            top = titleText,
                            bl = bottomText,
                            text = listOf(titleText, rulesText).filter { it.isNotBlank() }.joinToString("\n"),
                            bottomFull = bottomText,
                            bottomRight = br,
                            bottomEdge = edge,
                        )
                    } else if (identityReady || nameAndCnStable || stripsEnough) {
                        com.scantrader.app.scan.ScanDebug.d(
                            when {
                                identityReady -> "OCR fast-path identity ready"
                                nameAndCnStable -> "OCR skip extra passes (name+cn stable)"
                                else -> "OCR strips + full card"
                            },
                        )
                        val fullBitmap = if (autoMode) {
                            downscaleForOcr(croppedFull, AUTO_FULL_MAX_SIDE)
                        } else {
                            cropped
                        }
                        val fullText = runCatching {
                            app.ocr.recognize(fullBitmap, cjk = isPokemon && !autoMode)
                        }.getOrDefault("")
                        HexOcrBundle(
                            top = top,
                            bl = bl,
                            text = com.scantrader.app.scan.FullCardOcr.text(fullText, top),
                            bottomFull = bl,
                            bottomRight = br,
                            bottomEdge = edge,
                        )
                    } else {
                        val fullBitmap = if (autoMode) {
                            downscaleForOcr(croppedFull, AUTO_FULL_MAX_SIDE)
                        } else {
                            cropped
                        }
                        val fullJob = async {
                            runCatching {
                                // Auto Pokémon: latin-only full pass; CJK only on manual.
                                app.ocr.recognize(fullBitmap, cjk = isPokemon && !autoMode)
                            }.getOrDefault("")
                        }
                        val bfJob = async {
                            runCatching {
                                app.ocr.recognize(
                                    com.scantrader.app.scan.CardFrameGeometry.bottomStrip(fullBitmap),
                                )
                            }.getOrDefault("")
                        }
                        val fullBrJob = async {
                            if (!readRight || br.isNotBlank() || ctCorner != null) {
                                br
                            } else {
                                runCatching {
                                    app.ocr.recognize(
                                        com.scantrader.app.scan.CardFrameGeometry.bottomRightStrip(fullBitmap),
                                        enhance = true,
                                    )
                                }.getOrDefault("")
                            }
                        }
                        val beJob = async {
                            if (!isPokemon || edge.isNotBlank()) {
                                edge
                            } else {
                                runCatching {
                                    app.ocr.recognize(
                                        com.scantrader.app.scan.CardFrameGeometry.bottomEdgeStrip(fullBitmap),
                                        enhance = true,
                                    )
                                }.getOrDefault("")
                            }
                        }
                        HexOcrBundle(
                            top = top,
                            bl = bl,
                            text = fullJob.await(),
                            bottomFull = bfJob.await(),
                            bottomRight = fullBrJob.await(),
                            bottomEdge = beJob.await(),
                        )
                    }
                }
            val ocrMs = System.currentTimeMillis() - tOcr0
            // MTG: bottom-left first (set+number). Pokémon: edge/right first for vintage, left last.
            val bottomText = buildString {
                if (isMtg) {
                    if (bottomLeft.isNotBlank()) append(bottomLeft).append("\n")
                    if (bottomFull.isNotBlank() && bottomFull != bottomLeft) append(bottomFull)
                } else {
                    if (bottomEdge.isNotBlank()) append(bottomEdge).append("\n")
                    if (bottomRight.isNotBlank()) append(bottomRight).append("\n")
                    append(bottomFull)
                    if (bottomLeft.isNotBlank()) append("\n").append(bottomLeft)
                }
            }
            var parsed = com.scantrader.app.scan.OcrParser.parse(
                rawText = text,
                game = game.value,
                bottomPriorityText = bottomText,
                namePriorityText = topNameText,
            )
            com.scantrader.app.scan.ScanDebug.d(
                "OCR fullChars=${text.length} topChars=${topNameText.length} " +
                    "bottomChars=${bottomText.length} bl=${bottomLeft.length} br=${bottomRight.length} " +
                    "parsed name=${parsed.nameGuess} cn=${parsed.collectorNumber} " +
                    "set=${parsed.setCode} count=${parsed.setCardCount} ocrMs=$ocrMs",
            )
            val knownSet = KnownSetCodes.scrub(
                game.value,
                parsed,
                if (game.value == Game.POKEMON) app.expansionResolver.pokemonCodes() else emptySet(),
            )
            if (knownSet.setCode != parsed.setCode) {
                com.scantrader.app.scan.ScanDebug.d(
                    "set discarded (unknown set code) set=${parsed.setCode}",
                )
                parsed = knownSet
            }
            if (game.value == Game.MTG) {
                val scrubbed = rejectedSets.scrub(parsed)
                if (scrubbed.setCode != parsed.setCode) {
                    com.scantrader.app.scan.ScanDebug.d(
                        "set discarded (not a printing of ${parsed.nameGuess}) set=${parsed.setCode}",
                    )
                    parsed = scrubbed
                }
            }
            if (topNameText.isNotBlank()) {
                com.scantrader.app.scan.ScanDebug.d(
                    "OCR top snippet=${topNameText.take(100).replace("\n", " | ")}",
                )
            }
            if (text.isNotBlank()) {
                com.scantrader.app.scan.ScanDebug.d("OCR full snippet=${text.take(180).replace("\n", " | ")}")
            }
            if (bottomLeft.isNotBlank()) {
                com.scantrader.app.scan.ScanDebug.d(
                    "OCR bottom-left snippet=${bottomLeft.take(80).replace("\n", " | ")}",
                )
            }
            if (bottomRight.isNotBlank()) {
                com.scantrader.app.scan.ScanDebug.d("OCR bottom-right snippet=${bottomRight.take(80).replace("\n", " | ")}")
            } else if (bottomFull.isNotBlank()) {
                com.scantrader.app.scan.ScanDebug.d("OCR bottom snippet=${bottomFull.take(120).replace("\n", " | ")}")
            }

            if (autoMode && manualCapture.get()) return@withContext false
            // Auto: empty strips → skip network/vision entirely.
            if (autoMode && topNameText.isBlank() && bottomLeft.isBlank() &&
                text.isBlank() && bottomText.isBlank()
            ) {
                com.scantrader.app.scan.ScanDebug.d(
                    "result candidates=0 top=null autoOk=false earlyAbort " +
                        "requireMatch=$requireMatch ocrMs=$ocrMs catalogMs=0 " +
                        "ms=${System.currentTimeMillis() - t0}",
                )
                logTiming("empty", ocrMs, 0, System.currentTimeMillis() - t0)
                if (acceptedLock.key != null) return@withContext false
                app.scanSession.resetResults()
                app.scanSession.game = game.value
                app.scanSession.errorMessage = missedCodeMessage()
                releaseFramedCard()
                return@withContext false
            }

            val lockedKey = if (autoMode) acceptedLock.key else null
            if (autoMode && lockedKey != null && acceptedLock.shouldIgnore(parsed)) {
                com.scantrader.app.scan.ScanDebug.d(
                    "frame ignored (candidate locked key=${acceptedLock.key}) " +
                        "name=${parsed.nameGuess} cn=${parsed.collectorNumber}",
                )
                return@withContext false
            }
            if (autoMode && lockedKey != null && acceptedLock.key == null) {
                cancelSpeculativeJob()
                speculativeCatalog.clear()
                catalogDebounce.reset()
                dismissConfirm = true
                com.scantrader.app.scan.ScanDebug.d(
                    "candidate lock released name=${parsed.nameGuess} cn=${parsed.collectorNumber}",
                )
            }
            if (autoMode && manualCapture.get()) return@withContext false
            if (autoMode) duplicateGuard.observe(parsed)
            // One Piece e Riftbound: il codice è piccolo. Un frame stabile che non lo rilegge
            // tiene l'ultimo codice, così il catalogo parte lo stesso. Un movimento azzera il codice.
            if (autoMode && codeIdentityGame() && parsed.collectorNumber.isNullOrBlank()) {
                val prev = catalogDebounce.votedFrame()
                val cn = prev?.collectorNumber?.takeIf { it.isNotBlank() }
                val set = prev?.setCode?.takeIf { it.isNotBlank() }
                val sameSet = parsed.setCode.isNullOrBlank() || set == null ||
                    parsed.setCode.equals(set, ignoreCase = true)
                if (cn != null && sameSet) {
                    parsed = parsed.copy(
                        collectorNumber = cn,
                        setCode = parsed.setCode ?: set,
                        setCardCount = parsed.setCardCount ?: prev?.setCardCount,
                    )
                    com.scantrader.app.scan.ScanDebug.d(
                        "code held cn=${parsed.collectorNumber} set=${parsed.setCode}",
                    )
                }
            }
            val debounceFrame = com.scantrader.app.data.catalog.CatalogQueryDebounce.Frame(
                name = parsed.nameGuess,
                collectorNumber = parsed.collectorNumber,
                setCode = parsed.setCode,
                setCardCount = parsed.setCardCount,
                pokemon = isPokemon,
            )
            val speculativeStep = if (autoMode && isPokemon) speculativeCatalog.onOcr(parsed) else null
            if (speculativeStep?.dropInFlight == true && speculativeStep.start != true) {
                cancelSpeculativeJob()
                com.scantrader.app.scan.ScanDebug.d(
                    "speculative dropped (name=${parsed.nameGuess} cn=${parsed.collectorNumber})",
                )
            }
            if (speculativeStep?.start == true) {
                catalogDebounce.shouldQuery(debounceFrame)
                startSpeculative(parsed)
                autoHold = AutoHold.SPECULATIVE
                app.scanSession.parsed = parsed
                logTiming("speculative-start", ocrMs, 0, System.currentTimeMillis() - t0)
                releaseFramedCard()
                return@withContext false
            }
            // A confirm already on screen keeps its card. Wiping here used to
            // abort the autosave while the same printing was still in frame.
            val keepShown = autoMode && acceptedLock.key != null
            if (!keepShown) {
                app.scanSession.resetResults()
            }
            app.scanSession.game = game.value

            val idReady = com.scantrader.app.scan.OcrParser.identityReadyForFastPath(parsed)
            val cooling = autoMode && app.scryfall.coolingDown()
            if (cooling) {
                catalogDebounce.invalidateLastQuery()
                com.scantrader.app.scan.ScanDebug.d("Scryfall cooldown")
            }
            val tCat0 = System.currentTimeMillis()
            val prefetched = if (speculativeStep?.accept == true) {
                val hits = takeSpeculative().orEmpty()
                val agreed = FrameNameGate.keep(hits, parsed)
                if (hits.isNotEmpty() && agreed.isEmpty()) {
                    com.scantrader.app.scan.ScanDebug.d(
                        "speculative dropped (name disagrees frame=${parsed.nameGuess} " +
                            "top=${hits.firstOrNull()?.name})",
                    )
                    null
                } else {
                    agreed.takeIf { it.isNotEmpty() }
                }
            } else {
                null
            }
            val sureFrame = autoMode && com.scantrader.app.scan.SureFrame.skipDebounce(
                name = parsed.nameGuess,
                collector = parsed.collectorNumber,
                confidence = null,
                strict = false,
            )
            if (sureFrame) {
                com.scantrader.app.scan.ScanDebug.d(
                    "debounce skipped (sure name+cn name=${parsed.nameGuess} cn=${parsed.collectorNumber})",
                )
            }
            val debounceWants = when {
                !autoMode -> true
                cooling -> false
                else -> catalogDebounce.shouldQuery(debounceFrame, sure = sureFrame)
            }
            // Prefetched hits already are the lookup. An empty prefetch still falls through once.
            val queryCatalog = prefetched == null &&
                (debounceWants || speculativeStep?.accept == true)
            // Majority name/cn/set over the recent frames. One FASE / asch read must not
            // be what we send to TCGdex, and it must not reset the stability clock.
            val voted = if (autoMode && !cooling) catalogDebounce.voted(parsed) else parsed
            val matched = if (autoMode) FrameQuery.resolve(parsed, voted) else voted
            val catalogIdentity = catalogIdentity(matched)
            val neuralOn = app.neuralPack.isInstalled(game.value)
            // No catalog yet and no neural pack: wait for a second identical id.
            // With a pack installed, the gallery still runs so a visual hit can autosave.
            if (autoMode && !queryCatalog && prefetched == null && !neuralOn) {
                autoHold = if (cooling) AutoHold.BUSY else AutoHold.UNSTABLE
                app.scanSession.parsed = matched
                com.scantrader.app.scan.ScanDebug.d(
                    "catalog skipped (OCR not stable yet) id=$catalogIdentity",
                )
                logTiming("catalog-skipped", ocrMs, 0, System.currentTimeMillis() - t0)
                releaseFramedCard()
                return@withContext false
            }
            // Old frames have no set and the collector jitters. The gallery id is
            // the stability key, so those frames still embed.
            val galleryCanStabilize = neuralOn && matched.setCode.isNullOrBlank()
            // Debounce hold: do not embed. The next frame is ~0.7s away and can query.
            // Cooldown cannot call Scryfall, so the gallery below is the lookup.
            if (autoMode && !queryCatalog && prefetched == null && !cooling && !galleryCanStabilize) {
                com.scantrader.app.scan.ScanDebug.d(
                    "catalog held reason=debounce id=$catalogIdentity neural=true",
                )
                autoHold = AutoHold.UNSTABLE
                app.scanSession.parsed = matched
                logTiming("catalog-held", ocrMs, 0, System.currentTimeMillis() - t0)
                releaseFramedCard()
                return@withContext false
            }
            if (autoMode && !queryCatalog && prefetched == null) {
                com.scantrader.app.scan.ScanDebug.d(
                    "catalog held reason=cooldown id=$catalogIdentity neural=true",
                )
            }
            // giochi CardTrader: l'immagine serve anche con il codice letto (sceglie fra le versioni)
            val neuralChoosesPrinting = game.value in app.ctGames && neuralOn
            val fingerprint = if (!queryCatalog || (autoMode && idReady && !neuralChoosesPrinting)) {
                com.scantrader.app.scan.ScanDebug.d("fingerprint skipped (auto id-ready)")
                null
            } else {
                runCatching {
                    com.scantrader.app.vision.ImageFingerprint.fromCardCrop(cropped)
                }.onFailure { com.scantrader.app.scan.ScanDebug.w("fingerprint failed", it) }
                    .getOrNull()
            }

            // The embed started with OCR. This only hydrates the ids it already ranked.
            suspend fun embedGallery(): List<IdentifiedCard> {
                val ranked = earlyRank?.await() ?: rankGuideOrEmpty(oriented, shot)
                if (ranked.isEmpty()) {
                    if (app.scanSession.guideViewWidth <= 1f || app.scanSession.guideViewHeight <= 1f) {
                        com.scantrader.app.scan.ScanDebug.d("gallery skipped (no guide crop)")
                    }
                    return emptyList()
                }
                val printedLang = (
                    app.scanSession.language ?: CardLanguage.ENGLISH
                    ).scryfallLang()
                return runCatching {
                    app.galleryMatcher.cardsFromRank(
                        game = game.value,
                        ranked = ranked,
                        parsed = matched,
                        printedLang = printedLang,
                    )
                }.onFailure {
                    if (it is CancellationException) throw it
                    com.scantrader.app.scan.ScanDebug.e("gallery hydrate failed", it)
                }.getOrDefault(emptyList())
            }

            val fetched = if (prefetched != null) {
                prefetched to emptyList<IdentifiedCard>()
            } else try {
                val galleryAlongside = com.scantrader.app.scan.HeavyVision.embedAlongsideCatalog(
                    autoMode = autoMode,
                    cooling = cooling,
                    queryCatalog = queryCatalog,
                    stabilizeByGallery = galleryCanStabilize && !queryCatalog,
                )
                val galleryJob = viewModelScope.async(Dispatchers.IO) {
                    if (!galleryAlongside) {
                        com.scantrader.app.scan.ScanDebug.d("gallery skipped (debounce)")
                        earlyRank?.cancel()
                        return@async emptyList()
                    }
                    embedGallery()
                }
                galleryHydrate = galleryJob
                val catalogHits = try {
                    if (!queryCatalog) {
                        emptyList()
                    } else {
                        app.catalog.identify(game.value, matched)
                    }
                } catch (busy: ScryfallBusyException) {
                    galleryJob.cancel()
                    throw busy
                } catch (t: Throwable) {
                    if (t is CancellationException) {
                        galleryJob.cancel()
                        throw t
                    }
                    com.scantrader.app.scan.ScanDebug.e("catalog.identify failed", t)
                    if (game.value == Game.RIFTBOUND || game.value in app.ctGames) {
                        app.scanSession.errorMessage = t.message
                    }
                    emptyList()
                }
                val strict = autoMode && com.scantrader.app.scan.AutoAnalysis.strictNameSetCn(
                    catalogHits,
                    matched,
                )
                catalogHits to com.scantrader.app.scan.CatalogGalleryJoin.afterCatalog(
                    strict = strict,
                    gallery = { galleryJob.await() },
                    cancelGallery = { galleryJob.cancel() },
                )
            } catch (busy: ScryfallBusyException) {
                if (!autoMode) throw busy
                catalogDebounce.invalidateLastQuery()
                autoHold = AutoHold.BUSY
                app.scanSession.parsed = matched
                com.scantrader.app.scan.ScanDebug.d("catalog stopped (Scryfall 429)")
                releaseFramedCard()
                return@withContext false
            }
            var catalogHits = fetched.first
            var galleryHits = fetched.second
            val galleryTopHit = galleryHits.firstOrNull()
            val galleryId = galleryTopHit?.scryfallId?.takeIf { it.isNotBlank() }
                ?: galleryTopHit?.tcgdexId?.takeIf { it.isNotBlank() }
            if (autoMode && galleryTopHit != null && acceptedLock.key != null &&
                galleryTopHit.identityKey() != acceptedLock.key
            ) {
                acceptedLock.clear()
                app.scanSession.resetResults()
                autoHold = AutoHold.SPECULATIVE
                dismissConfirm = true
                com.scantrader.app.scan.ScanDebug.d(
                    "card changed gallery=${galleryTopHit.name} id=${galleryTopHit.identityKey()}",
                )
            }
            if (!queryCatalog && galleryCanStabilize) {
                val stableGallery = galleryId != null && catalogDebounce.noteGallery(galleryId)
                if (stableGallery && catalogHits.isEmpty()) {
                    catalogHits = galleryHits
                    com.scantrader.app.scan.ScanDebug.d("catalog from gallery id=$galleryId")
                } else if (catalogHits.isEmpty()) {
                    autoHold = AutoHold.SPECULATIVE
                    com.scantrader.app.scan.ScanDebug.d(
                        "catalog held reason=debounce gallery=${galleryId ?: "none"}",
                    )
                    logTiming("catalog-held", ocrMs, System.currentTimeMillis() - tCat0, System.currentTimeMillis() - t0)
                    releaseFramedCard()
                    return@withContext false
                }
            }
            if (galleryHits.isEmpty() &&
                com.scantrader.app.scan.HeavyVision.embedAfterCatalog(
                    autoMode = autoMode,
                    queryCatalog = queryCatalog,
                    hitCount = catalogHits.size,
                    ranAlongside = com.scantrader.app.scan.HeavyVision.embedAlongsideCatalog(
                        autoMode = autoMode,
                        cooling = cooling,
                        queryCatalog = queryCatalog,
                        stabilizeByGallery = galleryCanStabilize && !queryCatalog,
                    ),
                )
            ) {
                galleryHits = embedGallery()
            }
            val catalogMs = System.currentTimeMillis() - tCat0
            com.scantrader.app.scan.ScanDebug.d(
                "catalogHits=${catalogHits.size} galleryHits=${galleryHits.size} " +
                    "galleryTop=${galleryHits.firstOrNull()?.let { "${it.name} v=${it.visualScore}" }} " +
                    "catalogMs=$catalogMs",
            )
            // Gallery hit with a conflicting title: do not wait out the stability loop.
            if (autoMode && catalogHits.isEmpty() && galleryHits.isNotEmpty()) {
                val preview = com.scantrader.app.vision.MatchFusion
                    .fuse(galleryHits, matched)
                    .firstOrNull()
                val previewGate = com.scantrader.app.vision.MatchFusion.evaluateAutoMatch(preview, matched)
                if (!previewGate.accepted && previewGate.nameConflict &&
                    catalogDebounce.forceQuery(catalogIdentity)
                ) {
                    com.scantrader.app.scan.ScanDebug.d(
                        "catalog now (nameConflict) id=$catalogIdentity",
                    )
                    catalogHits = try {
                        app.catalog.identify(game.value, matched)
                    } catch (busy: ScryfallBusyException) {
                        catalogDebounce.invalidateLastQuery()
                        autoHold = AutoHold.BUSY
                        app.scanSession.parsed = matched
                        com.scantrader.app.scan.ScanDebug.d("catalog stopped (Scryfall 429)")
                        releaseFramedCard()
                        return@withContext false
                    } catch (t: Throwable) {
                        com.scantrader.app.scan.ScanDebug.e("catalog.identify failed", t)
                        emptyList()
                    }
                }
            }
            // Autosave must not wait on the card-art download. Confirm loads it with Coil.
            val fingerprintRanked = if (autoMode) {
                if (fingerprint != null && catalogHits.isNotEmpty()) {
                    com.scantrader.app.scan.ScanDebug.d("card image async (autosave)")
                }
                catalogHits
            } else if (fingerprint != null && catalogHits.isNotEmpty() &&
                game.value != Game.RIFTBOUND && game.value !in app.ctGames
            ) {
                // giochi CardTrader: le versioni (normale, Pre-release, promo) hanno quasi la stessa arte,
                // l'ordine resta quello del catalogo (prima il numero esatto)
                runCatching { app.visualRanker.rank(fingerprint, catalogHits, matched, shot) }
                    .onFailure { com.scantrader.app.scan.ScanDebug.w("visualRanker failed", it) }
                    .getOrDefault(catalogHits)
            } else {
                catalogHits
            }
            val merged = com.scantrader.app.vision.mergeHybridCandidates(fingerprintRanked, galleryHits)
            val guarded = if (game.value == Game.MTG) {
                rejectedSets.note(matched, merged)
                val cleaned = SetPrintingGuard.discardUnknownSet(matched, merged)
                if (cleaned.setCode != matched.setCode) {
                    com.scantrader.app.scan.ScanDebug.d(
                        "set discarded (not a printing of ${matched.nameGuess}) set=${matched.setCode}",
                    )
                }
                cleaned
            } else {
                matched
            }
            val forScore = if (guarded.setCode != matched.setCode) {
                merged.map { it.copy(ocrScore = null) }
            } else {
                merged
            }
            val fused = com.scantrader.app.vision.MatchFusion.fuse(forScore, guarded)
                .distinctBy {
                    it.scryfallId
                        ?: it.tcgdexId
                        ?: "${it.setCode}-${it.collectorNumber}-${it.name}"
                }
                .take(12)
            val candidates = FrameNameGate.keep(fused, parsed)
            val fusedTop = fused.firstOrNull()
            val topKept = fusedTop == null ||
                candidates.any { it.identityKey() == fusedTop.identityKey() }
            if (!topKept) {
                com.scantrader.app.scan.ScanDebug.d(
                    "result dropped (name disagrees frame=${parsed.nameGuess} " +
                        "top=${fusedTop?.name} catalog=${fusedTop?.catalogName} " +
                        "printed=${fusedTop?.printedName})",
                )
            }
            val top = candidates.firstOrNull()
            val gateParsed = if (FrameNameGate.confidentTitle(parsed.nameGuess) != null) {
                guarded.copy(nameGuess = parsed.nameGuess)
            } else {
                guarded
            }
            // Score a dropped id hit so a name mismatch is nameConflict, not noTop.
            val gateSubject = top ?: fused.firstOrNull()
            var gate = com.scantrader.app.vision.MatchFusion.evaluateAutoMatch(
                gateSubject,
                gateParsed,
                candidates,
            )
            if (requireMatch && top != null && !gate.accepted && stableTop.ready(top, gate)) {
                com.scantrader.app.scan.ScanDebug.d(
                    "stable top accept set=${top.setCode} cn=${top.collectorNumber}",
                )
                gate = gate.copy(accepted = true, reason = "stableTop")
            } else if (top == null || gate.nameConflict || !gate.nameOk) {
                stableTop.reset()
            }
            val autoOk = gate.accepted && top != null
            val ocrTitle = matched.nameGuess ?: parsed.nameGuess
            val resolved = top?.let {
                com.scantrader.app.data.catalog.CardLanguageDetector.resolveCopyLanguage(
                    it,
                    ocrTitle,
                    matched.collectorLang ?: matched.printedLang,
                    ocrText = text,
                )
            }
            val copyTop = resolved?.card
            val handed = com.scantrader.app.data.catalog.CardLanguageDetector.handedLanguage(
                resolved?.detection,
            )
            if (requireMatch && !autoFrames.isCurrent(generation)) {
                releaseFramedCard()
                return@withContext false
            }
            app.scanSession.pendingLanguage = if (handed != null) resolved?.detection else null
            if (handed != null) {
                app.scanSession.language = handed
                app.scanSession.languageEvidence = resolved?.detection?.evidence
            }
            if (resolved != null &&
                (resolved.detection.language != null || !matched.printedLang.isNullOrBlank())
            ) {
                com.scantrader.app.scan.ScanDebug.d(
                    "${resolved.detection.logLine()} ocr=${ocrTitle.orEmpty()} " +
                        "token=${(matched.collectorLang ?: matched.printedLang).orEmpty()} " +
                        "printed=${copyTop?.printedLang} catalog=${copyTop?.catalogLang}",
                )
            }
            val topKey = copyTop?.let { autoCardKey(it) }
            val blockedSameCard = requireMatch &&
                autoOk &&
                topKey != null &&
                topKey == acceptedLock.key
            val duplicateBlocked = requireMatch &&
                autoOk &&
                topKey != null &&
                !duplicateGuard.allowAutoSave(topKey)
            val repeatCard = if (
                copyTop != null &&
                com.scantrader.app.scan.ManualShutter.blockRepeatPrinting(
                    autoMode = requireMatch && autoOk,
                    sameAsLast = consecutiveGuard.sameAsLast(copyTop),
                )
            ) {
                copyTop
            } else {
                null
            }
            val consecutiveBlocked = repeatCard != null
            val acceptAuto = autoOk && !blockedSameCard && !duplicateBlocked && !consecutiveBlocked
            // One Piece, Dragon Ball, Yu-Gi-Oh!, Union Arena: codice letto ma piu' versioni con lo stesso codice.
            // L'autoscan apre la conferma per scegliere (senza salvataggio automatico), una volta per codice.
            // Anche senza codice, se l'immagine indica una carta ma non abbastanza netta per salvarla da sola.
            val readCode = matched.collectorNumber?.takeIf { it.isNotBlank() }?.let { "${matched.setCode}|$it" }
                ?: top?.ctBlueprintId?.takeIf { (top.visualScore ?: 0f) >= com.scantrader.app.vision.MatchFusion.CT_VISUAL_MIN }?.let { "bp|$it" }
            if (readCode != null && readCode != lastVariantKey) lastVariantKey = null
            val variantKey = readCode.takeIf {
                requireMatch && !autoOk && game.value in app.ctGames &&
                    it != null && ((gate.cnOk && candidates.size > 1) || it.startsWith("bp|"))
            }
            val chooseVersion = variantKey != null && variantKey != lastVariantKey && !duplicateBlocked && !consecutiveBlocked
            if (chooseVersion) {
                lastVariantKey = variantKey
                com.scantrader.app.scan.ScanDebug.d("ct variants: conferma per scegliere la versione code=$variantKey n=${candidates.size}")
            }
            if (duplicateBlocked) {
                com.scantrader.app.scan.ScanDebug.d(
                    "autosave: skipped (same card still in frame key=$topKey)",
                )
            }
            if (repeatCard != null) {
                repeatPrinting = true
                com.scantrader.app.scan.ScanDebug.d(
                    "autosave: skipped (same printing as last accepted " +
                        "set=${repeatCard.setCode} cn=${repeatCard.collectorNumber} " +
                        "lang=${repeatCard.printedLang ?: repeatCard.catalogLang} " +
                        "finish=${repeatCard.finish ?: "standard"})",
                )
            }
            val savedNow = app.scanSession.lastSaved.value
            val recognized = copyTop ?: top
            val identitySame = savedNow?.entryId != null &&
                recognized != null &&
                recognized.identityKey() == savedNow.identityKey
            if (duplicateBlocked || repeatCard != null || identitySame) {
                if (duplicateBlocked || repeatCard != null) armPrintingHold(croppedFull)
                markHeldFrame(copyTop?.name ?: parsed.nameGuess, recognized?.identityKey())
            } else if (parsed.nameGuess != null || top != null) {
                app.scanSession.noteFramed(
                    sameAsSaved = false,
                    recognizedName = top?.name ?: parsed.nameGuess,
                    sameIdentity = false,
                )
            } else if (requireMatch) {
                releaseFramedCard()
            }
            val publishAuto = synchronized(manualCapture) {
                if (requireMatch && manualCapture.get()) {
                    false
                } else {
                    if (requireMatch && acceptAuto) {
                        copyTop?.let { acceptedCard ->
                            app.scanSession.pendingAutoSave = acceptedCard
                            armPrintingHold(croppedFull)
                            acceptedLock.lock(
                                key = autoCardKey(acceptedCard),
                                collectorNumber = acceptedCard.collectorNumber,
                                name = FrameNameGate.confidentTitle(parsed.nameGuess)
                                    ?: matched.nameGuess
                                    ?: acceptedCard.printedName
                                    ?: acceptedCard.name,
                            )
                            consecutiveGuard.noteAccepted(acceptedCard)
                        }
                    }
                    true
                }
            }
            if (!publishAuto) return@withContext false
            candidates.take(3).forEachIndexed { i, c ->
                com.scantrader.app.scan.ScanDebug.d(
                    "cand[$i] ${c.name} | set=${c.setCode} cn=${c.collectorNumber} " +
                        "ocr=${c.ocrScore} visual=${c.visualScore} conf=${c.matchConfidence}",
                )
            }
            com.scantrader.app.scan.ScanDebug.d(
                "gate autoOk=$autoOk strict=${gate.strict} reason=${gate.reason} " +
                    "nameOk=${gate.nameOk} nameConflict=${gate.nameConflict} " +
                    "cnOk=${gate.cnOk} setOk=${gate.setOk} countOk=${gate.countOk} " +
                    "shortCn=${gate.shortCn} conf=${gate.confidence}",
            )
            com.scantrader.app.scan.ScanDebug.decision(
                "decision ocr=${parsed.nameGuess.orEmpty()} candidate=${top?.name.orEmpty()} " +
                    "set=${top?.setCode.orEmpty()} cn=${top?.collectorNumber.orEmpty()} " +
                    "reason=${gate.reason} autosave=${requireMatch && acceptAuto}",
            )
            com.scantrader.app.scan.ScanDebug.d(
                "result candidates=${candidates.size} top=${top?.name} " +
                    "set=${top?.setCode} cn=${top?.collectorNumber} " +
                    "ocr=${top?.ocrScore} visual=${top?.visualScore} conf=${top?.matchConfidence} " +
                    "autoOk=$autoOk sameBlock=$blockedSameCard requireMatch=$requireMatch " +
                    "ocrMs=$ocrMs catalogMs=$catalogMs ms=${System.currentTimeMillis() - t0}",
            )
            logTiming(
                stage = if (requireMatch && acceptAuto) "match" else "result",
                ocrMs = ocrMs,
                catalogMs = catalogMs,
                totalMs = System.currentTimeMillis() - t0,
            )
            if (requireMatch && acceptAuto && defaults.value.recognitionSound) {
                com.scantrader.app.scan.RecognitionSound.play(app, enabled = true)
            }
            if (requireMatch && (duplicateBlocked || consecutiveBlocked || (candidates.isEmpty() && fused.isNotEmpty()))) {
                autoHold = AutoHold.UNSTABLE
                // Do not publish this hit. resetResults already dropped the previous
                // card, so the confirm screen cannot keep showing it as the new one.
                return@withContext false
            }
            app.scanSession.ocrText = buildString {
                append(text)
                if (topNameText.isNotBlank() && !text.contains(topNameText)) {
                    append("\n").append(topNameText)
                }
                if (bottomText.isNotBlank()) {
                    append("\n--- bottom ---\n")
                    append(bottomText)
                }
            }
            app.scanSession.parsed = matched
            app.scanSession.queryFingerprint = fingerprint
            app.scanSession.candidates = if (copyTop != null && copyTop != top) {
                listOf(copyTop) + candidates.drop(1)
            } else {
                candidates
            }
            app.scanSession.autoMatch = gate
            app.scanSession.autoMatchCardKey = topKey
            if (candidates.isEmpty() && text.isBlank() && bottomText.isBlank()) {
                app.scanSession.errorMessage = missedCodeMessage()
            } else if (candidates.isEmpty() && game.value == Game.RIFTBOUND && app.riftbound.lastError != null) {
                app.scanSession.errorMessage = app.riftbound.lastError
            } else if (candidates.isEmpty() && app.ctGames[game.value]?.lastError != null) {
                app.scanSession.errorMessage = app.ctGames[game.value]?.lastError
            } else if (candidates.isEmpty()) {
                app.scanSession.errorMessage = notFoundMessage()
            } else {
                app.scanSession.errorMessage = null
            }
            if (requireMatch && acceptAuto && isPokemon) {
                scheduleRulesOcr(croppedFull)
            }
            // Magic: no Latin words and no collector code may be a Japanese or Chinese
            // print. One CJK read after the match, never on the scan path.
            if (isMtg && handed == null && (!requireMatch || acceptAuto) && copyTop != null &&
                com.scantrader.app.data.catalog.language.MagicLanguageStrategy.needsScriptPass(
                    ocrTitle,
                    app.scanSession.ocrText,
                    matched.collectorLang ?: matched.printedLang,
                )
            ) {
                scheduleScriptOcr(croppedFull)
            }
            if (requireMatch) acceptAuto || chooseVersion else true
            } finally {
                earlyRank?.let { if (it.isActive) it.cancel() }
                galleryHydrate?.cancel()
                if (lease != null) {
                    if (!isActive) {
                        // Cancelled: ML Kit may still read a crop. The GC frees them.
                        lease.abandon()
                    } else {
                        val rank = earlyRank
                        val hydrate = galleryHydrate
                        viewModelScope.launch {
                            rank?.join()
                            hydrate?.join()
                            lease.releaseAll()
                        }
                    }
                }
                com.scantrader.app.scan.ScanDebug.shot(
                    embedMs = shot.embedMs,
                    rotationSkipped = shot.rotationSkipped,
                    rankerSkipped = shot.rankerSkipped,
                    totalMs = System.currentTimeMillis() - t0,
                )
            }
        }
    }

    private fun codeIdentityGame(): Boolean =
        game.value == Game.ONE_PIECE || game.value == Game.RIFTBOUND

    private fun missedCodeMessage(): String = when (game.value) {
        Game.ONE_PIECE ->
            "Nessun codice letto. Inquadra tutta la carta, soprattutto il basso a destra (OP02-013)."
        Game.RIFTBOUND ->
            "Nessun codice letto. Inquadra tutta la carta, soprattutto il basso a sinistra (OGN • 001/298)."
        else ->
            "Nessun testo letto. Inquadra tutta la carta, soprattutto il basso a sinistra (numero + set)."
    }

    private fun notFoundMessage(): String = when (game.value) {
        Game.ONE_PIECE ->
            "Carta non trovata. Controlla il codice in basso a destra e il token CardTrader in Impostazioni."
        Game.RIFTBOUND ->
            "Carta non trovata. Controlla il codice in basso a sinistra e il token CardTrader in Impostazioni."
        else ->
            "Carta non trovata. Verifica numero e set in basso a sinistra, oppure cerca manualmente."
    }

    private fun catalogIdentity(parsed: ParsedCardText): String =
        listOf(parsed.nameGuess, parsed.collectorNumber, parsed.setCode)
            .joinToString("|") { it.orEmpty().trim().lowercase() }

    private enum class AutoHold { NONE, BUSY, UNSTABLE, SPECULATIVE }

    /** Drop the previous framed title when this auto frame ends without a new card. */
    private fun releaseFramedCard() {
        if (acceptedLock.key != null) return
        app.scanSession.noteFramed(sameAsSaved = false, recognizedName = null)
    }

    private fun clearSameCardLock() {
        acceptedLock.clear()
        duplicateGuard.clear()
        consecutiveGuard.clear()
        heldPrintingLuma = null
        cancelSpeculative()
        catalogDebounce.reset()
        rejectedSets.clear()
        stableTop.reset()
    }

    /**
     * Same saved printing, still filling the guide: skip OCR and Milo.
     * A real image change clears the hold and this frame continues.
     */
    private fun pauseSamePrinting(bitmap: android.graphics.Bitmap): Boolean {
        val held = heldPrintingLuma ?: return false
        val luma = runCatching { FrameGate.sampleLuma(bitmap) }.getOrNull() ?: return false
        if (com.scantrader.app.scan.SameCardHold.unchanged(held, luma)) {
            repeatPrinting = true
            autoHold = AutoHold.UNSTABLE
            markHeldFrame(app.scanSession.lastSaved.value?.name ?: app.scanSession.pendingAutoSave?.name)
            com.scantrader.app.scan.ScanDebug.d("vision paused (same printing still framed)")
            return true
        }
        heldPrintingLuma = null
        app.scanSession.noteFramed(sameAsSaved = false, recognizedName = null)
        com.scantrader.app.scan.ScanDebug.d("vision resumed (frame changed)")
        return false
    }

    private fun armPrintingHold(bitmap: android.graphics.Bitmap) {
        heldPrintingLuma = runCatching { FrameGate.sampleLuma(bitmap) }.getOrNull() ?: heldPrintingLuma
        com.scantrader.app.scan.ScanDebug.d("vision hold (same printing)")
    }

    /** «Già salvata» only when this frame is the card already written. */
    private fun markHeldFrame(name: String?, recognizedKey: String? = null) {
        val saved = app.scanSession.lastSaved.value
        val pending = app.scanSession.pendingAutoSave
        val held = saved != null && (pending == null || pending.identityKey() == saved.identityKey)
        val identitySame = saved?.entryId != null && when {
            recognizedKey != null -> recognizedKey == saved.identityKey
            else -> held
        }
        app.scanSession.noteFramed(
            sameAsSaved = held || identitySame,
            recognizedName = name ?: saved?.name,
            sameIdentity = identitySame,
        )
    }

    private fun skipUnstableFrame(bitmap: android.graphics.Bitmap, startedAt: Long): Boolean {
        val luma = runCatching { FrameGate.sampleLuma(bitmap) }.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        val previous = lastLuma
        val since = if (lastLumaAtMs == 0L) 0L else now - lastLumaAtMs
        val motion = if (previous != null && previous.size == luma.size) {
            FrameGate.motionMeanAbs(previous, luma)
        } else {
            null
        }
        val blur = FrameGate.blurScore(luma, FrameGate.SAMPLE_WIDTH)
        lastLuma = luma
        lastLumaAtMs = now
        val reason = FrameGate.skipReason(blur, motion, since) ?: return false
        if (reason == "motion") {
            duplicateGuard.noteSceneChanged()
            if (codeIdentityGame()) catalogDebounce.reset()
        }
        autoHold = AutoHold.UNSTABLE
        logTiming("skip-$reason", 0, 0, now - startedAt)
        releaseFramedCard()
        return true
    }

    private fun startSpeculative(parsed: ParsedCardText) {
        val previous = speculativeDeferred
        val gameNow = game.value
        val deferred = viewModelScope.async(Dispatchers.IO) {
            try {
                app.catalog.identify(gameNow, parsed)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                com.scantrader.app.scan.ScanDebug.e("speculative identify failed", error)
                emptyList()
            }
        }
        speculativeDeferred = deferred
        speculativeInFlight.set(true)
        deferred.invokeOnCompletion {
            if (speculativeDeferred === deferred) speculativeInFlight.set(false)
        }
        previous?.cancel()
    }

    private suspend fun takeSpeculative(): List<IdentifiedCard>? {
        val deferred = speculativeDeferred ?: return null
        speculativeDeferred = null
        speculativeInFlight.set(false)
        return try {
            deferred.await()
        } catch (cancel: CancellationException) {
            if (!coroutineContext.isActive) throw cancel
            null
        }
    }

    private fun cancelSpeculativeJob() {
        speculativeDeferred?.cancel()
        speculativeDeferred = null
        speculativeInFlight.set(false)
    }

    private fun cancelSpeculative() {
        speculativeCatalog.clear()
        cancelSpeculativeJob()
        lastLuma = null
        lastLumaAtMs = 0L
    }

    /**
     * Gallery rank of the guide quad. Out of memory here only drops the image
     * match: OCR and the catalog still give candidates.
     */
    private suspend fun rankGuideOrEmpty(
        oriented: android.graphics.Bitmap,
        shot: com.scantrader.app.scan.ShotClock,
    ): List<Pair<String, Float>> = com.scantrader.app.scan.ScanErrors.orOnOutOfMemory(
        fallback = emptyList(),
        onOom = { com.scantrader.app.scan.ScanDebug.w("gallery out of memory, image match skipped", it) },
    ) {
        app.galleryMatcher.rankFromGuide(
            game = game.value,
            source = oriented,
            viewWidth = app.scanSession.guideViewWidth,
            viewHeight = app.scanSession.guideViewHeight,
            shot = shot,
        )
    }

    /** Attack / rules text for language keywords. Runs after the match is already shown. */
    private fun scheduleRulesOcr(cardCrop: android.graphics.Bitmap) {
        val source = downscaleForOcr(cardCrop, AUTO_FULL_MAX_SIDE)
        val strip = com.scantrader.app.scan.CardFrameGeometry.trainerRulesStrip(source)
        val gen = ++app.scanSession.ocrGeneration
        app.scanSession.rulesPending = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rules = runCatching { app.ocr.recognize(strip) }.getOrDefault("")
                if (app.scanSession.ocrGeneration == gen && rules.isNotBlank()) {
                    val existing = app.scanSession.ocrText
                    if (!existing.contains(rules)) {
                        app.scanSession.ocrText = existing + "\n" + rules
                    }
                }
            } finally {
                if (app.scanSession.ocrGeneration == gen) {
                    app.scanSession.rulesPending = false
                }
            }
        }
    }

    /** Japanese and Chinese recognizers on the whole card, for Magic script detection. Off the scan path. */
    private fun scheduleScriptOcr(cardCrop: android.graphics.Bitmap) {
        // Own copy: the scan may recycle its crop once this frame is done.
        val scaled = downscaleForOcr(cardCrop, AUTO_FULL_MAX_SIDE)
        val source = if (scaled === cardCrop) {
            cardCrop.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return
        } else {
            scaled
        }
        val gen = ++app.scanSession.ocrGeneration
        app.scanSession.rulesPending = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // CardOcr recycles [source] once both ML Kit tasks are done, even on cancel.
                val script = runCatching { app.ocr.recognizeCjk(source, recycleWhenDone = true) }.getOrDefault("")
                if (app.scanSession.ocrGeneration == gen && script.isNotBlank()) {
                    val existing = app.scanSession.ocrText
                    // Before the bottom block, so it is read as card text.
                    val marker = "\n--- bottom ---\n"
                    app.scanSession.ocrText = if (existing.contains(marker)) {
                        existing.replaceFirst(marker, "\n" + script + marker)
                    } else {
                        existing + "\n" + script
                    }
                }
                com.scantrader.app.scan.ScanDebug.d("lang: script pass chars=${script.length}")
            } finally {
                if (app.scanSession.ocrGeneration == gen) {
                    app.scanSession.rulesPending = false
                }
            }
        }
    }

    private fun logTiming(stage: String, ocrMs: Long, catalogMs: Long, totalMs: Long) {
        com.scantrader.app.scan.ScanDebug.d(
            "timing: stage=$stage ocrMs=$ocrMs catalogMs=$catalogMs totalMs=$totalMs",
        )
    }

    private fun autoCardKey(card: IdentifiedCard): String = card.identityKey()

    private data class HexOcrBundle(
        val top: String,
        val bl: String,
        val text: String,
        val bottomFull: String,
        val bottomRight: String,
        val bottomEdge: String,
    )

    /** Cap OCR resolution — 4K stills are ~3× slower with no accuracy gain. */
    private fun downscaleForOcr(source: android.graphics.Bitmap, maxSide: Int): android.graphics.Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxSide) return source
        val scale = maxSide.toFloat() / longest
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        return android.graphics.Bitmap.createScaledBitmap(source, w, h, true)
    }

    companion object {
        /** Gap after an auto attempt finishes before accepting another frame. */
        private const val AUTO_COOLDOWN_MS = 280L
        /** Collector strips. The title strip uses [AUTO_TITLE_MAX_SIDE] so long names survive. */
        private const val AUTO_STRIP_MAX_SIDE = 480
        /** Title band. 480px on the whole card was dropping "Down, Down to Goblin-town". */
        private const val AUTO_TITLE_MAX_SIDE = 960
        /** Full-card fallback and the deferred rules strip. */
        private const val AUTO_FULL_MAX_SIDE = 640
        private const val MANUAL_OCR_MAX_SIDE = 1400
        /** Frames without the locked card before auto-scan may accept again. */
        private const val SAME_CARD_CLEAR_FRAMES = 3

        fun factory(app: ScanTraderApp) = factoryOf { ScanViewModel(app) }
    }
}

class ConfirmViewModel(private val app: ScanTraderApp) : ViewModel() {
    val collections: StateFlow<List<CollectionEntity>> =
        app.repository.collectionList()
            .map { list -> list.filter { it.id != app.tracker.mirrorId } } // non si salvano scansioni nella collezione "Cardtrader"
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val defaults: StateFlow<ScanDefaults> =
        app.prefs.defaults.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ScanDefaults(CardLanguage.ENGLISH, CardCondition.NEAR_MINT),
        )
    val candidates: StateFlow<List<IdentifiedCard>> = app.scanSession.candidatesFlow
    val searching = MutableStateFlow(false)
    val saving = MutableStateFlow(false)
    val parsed get() = app.scanSession.parsed
    val errorMessage get() = app.scanSession.errorMessage
    val preferredCollectionId: Long? get() = app.scanSession.targetCollectionId
    val sessionLanguage: CardLanguage? get() = app.scanSession.language
    val pendingLanguage: com.scantrader.app.data.catalog.CardLanguageDetector.Detection?
        get() = app.scanSession.pendingLanguage
    val sessionCondition: CardCondition? get() = app.scanSession.condition
    /** True when the confirm screen was reached via auto-scan hit. */
    val fromAutoScan: Boolean
        get() = com.scantrader.app.scan.ManualShutter.confirmFromAutoScan(
            app.scanSession.autoScan,
            app.scanSession.manualConfirm,
        )
    val autoMatch: com.scantrader.app.vision.MatchFusion.AutoMatchDecision?
        get() = app.scanSession.autoMatch
    val autoMatchCardKey: String? get() = app.scanSession.autoMatchCardKey
    val pendingAutoSave: IdentifiedCard? get() = app.scanSession.pendingAutoSave

    init {
        viewModelScope.launch { app.repository.ensureDefaultCollection() }
    }

    fun reload() {
        app.scanSession.candidates = app.scanSession.candidates.toList()
    }

    fun search(query: String) {
        viewModelScope.launch {
            searching.value = true
            try {
                val parsedText = app.scanSession.parsed
                    ?: com.scantrader.app.data.model.ParsedCardText(query, null, null)
                val hits = app.catalog.identify(app.scanSession.game, parsedText, query)
                val fingerprint = app.scanSession.queryFingerprint
                val ranked = if (fingerprint != null && hits.isNotEmpty()) {
                    runCatching {
                        app.visualRanker.rank(fingerprint, hits, parsedText)
                    }.getOrDefault(hits)
                } else {
                    hits
                }
                val fused = com.scantrader.app.vision.MatchFusion.fuse(ranked, parsedText)
                app.scanSession.candidates = fused
            } catch (t: Throwable) {
                app.scanSession.candidates = emptyList()
                if (app.scanSession.game == Game.RIFTBOUND) app.scanSession.errorMessage = t.message
            } finally {
                searching.value = false
            }
        }
    }

    fun setLanguage(language: CardLanguage) {
        app.scanSession.language = language
        viewModelScope.launch { app.prefs.setLanguage(language) }
    }

    /** Remote language, applied only while this confirm has not been saved. */
    val liveLanguage = MutableStateFlow<CardLanguage?>(null)
    private val languageFrozen = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun detectCardLanguage(card: IdentifiedCard): com.scantrader.app.ui.confirm.LanguageVerdict {
        // Yu-Gi-Oh!: la lingua e' nel codice stampato (POTD-IT003)
        if (card.game == Game.YUGIOH) {
            val printed = app.scanSession.parsed?.printedLang?.let { CardLanguage.fromCatalogCode(it) }
            if (printed != null) {
                com.scantrader.app.scan.ScanDebug.d("autosave: wait lang 0ms source=printed")
                return com.scantrader.app.ui.confirm.LanguageVerdict(printed, recognized = true)
            }
        }
        if (card.game == Game.MTG) return detectMagicLanguage(card)
        val started = System.currentTimeMillis()
        fun elapsed() = System.currentTimeMillis() - started
        fun left() = (com.scantrader.app.ui.confirm.AutoSaveSchedule.LANGUAGE_WAIT_CAP_MS - elapsed()).coerceAtLeast(0)
        var local = app.explainLocalLanguage(card)
        while (
            left() > 0 &&
            local.language == null &&
            com.scantrader.app.data.catalog.CardLanguageDetector.shouldWaitForRules(
                game = card.game,
                ocrName = app.scanSession.parsed?.nameGuess,
                ocrText = app.scanSession.ocrText,
                rulesPending = app.scanSession.rulesPending,
                waitedMs = elapsed(),
            )
        ) {
            delay(40)
            local = app.explainLocalLanguage(card)
        }
        val result = com.scantrader.app.ui.confirm.LanguageAutosave.resolve(
            local = local.takeIf { it.language != null },
            capMs = left(),
            scope = viewModelScope,
            remote = { app.detectLanguagePrinted(card) },
            onRemote = { detection -> publishLateLanguage(detection) },
        )
        val printed = app.scanSession.parsed?.printedLang?.let {
            com.scantrader.app.data.model.CardLanguage.fromCatalogCode(it)
        }
        val best = if (result.source == "timeout") {
            com.scantrader.app.ui.confirm.AutoSaveCommit.languageOnTimeout(
                lastSaved = app.scanSession.lastSaved.value?.language,
                session = app.scanSession.language,
                fallback = defaults.value.language,
                spanishClue = com.scantrader.app.ui.confirm.AutoSaveCommit.spanishClue(
                    app.scanSession.parsed?.nameGuess,
                    app.scanSession.ocrText,
                ),
            )
        } else {
            com.scantrader.app.ui.confirm.AutoSaveCommit.languageAfterWait(
                detected = result.language,
                local = local.language,
                printed = printed,
                session = app.scanSession.language,
                fallback = defaults.value.language,
            )
        }
        val parsedLang = app.scanSession.parsed
        com.scantrader.app.scan.ScanDebug.d(
            "autosave: wait lang ${result.waitedMs}ms source=${result.source} lang=${best.label} " +
                "ocr=${parsedLang?.nameGuess.orEmpty()} token=${parsedLang?.printedLang.orEmpty()} " +
                "evidence=${local.evidence.ifBlank { result.source }}",
        )
        app.scanSession.language = best
        liveLanguage.value = best
        return com.scantrader.app.ui.confirm.LanguageVerdict(best, recognized = true)
    }

    /**
     * Magic: collector code and printed words only, no printed-name download.
     * Waits only while a script pass is in flight (capped). A miss proposes the
     * previous card's language and reports it as not recognized.
     */
    private suspend fun detectMagicLanguage(card: IdentifiedCard): com.scantrader.app.ui.confirm.LanguageVerdict {
        liveLanguage.value = null
        val started = System.currentTimeMillis()
        fun elapsed() = System.currentTimeMillis() - started
        val cap = com.scantrader.app.ui.confirm.AutoSaveSchedule.LANGUAGE_WAIT_CAP_MS
        var local = app.explainLocalLanguage(card)
        while (
            elapsed() < cap &&
            local.language == null &&
            com.scantrader.app.data.catalog.CardLanguageDetector.shouldWaitForRules(
                game = card.game,
                ocrName = app.scanSession.parsed?.nameGuess,
                ocrText = app.scanSession.ocrText,
                rulesPending = app.scanSession.rulesPending,
                waitedMs = elapsed(),
                capMs = cap,
            )
        ) {
            delay(40)
            local = app.explainLocalLanguage(card)
        }
        val recognized = local.language
        val chosen = recognized ?: com.scantrader.app.ui.confirm.AutoSaveCommit.previousCardLanguage(
            lastSaved = app.scanSession.lastSaved.value?.language,
            session = app.scanSession.language,
            fallback = defaults.value.language,
        )
        val parsedLang = app.scanSession.parsed
        com.scantrader.app.scan.ScanDebug.d(
            "autosave: wait lang ${elapsed()}ms source=${if (recognized != null) "ocr" else "unrecognized"} " +
                "lang=${chosen.label} ocr=${parsedLang?.nameGuess.orEmpty()} " +
                "token=${(parsedLang?.collectorLang ?: parsedLang?.printedLang).orEmpty()} " +
                "evidence=${local.evidence.ifBlank { "none" }}",
        )
        if (recognized != null) {
            app.scanSession.language = recognized
            app.scanSession.languageEvidence = local.evidence
        }
        return com.scantrader.app.ui.confirm.LanguageVerdict(chosen, recognized = recognized != null)
    }

    private fun publishLateLanguage(detection: com.scantrader.app.data.catalog.CardLanguageDetector.Detection) {
        val language = detection.language ?: return
        if (languageFrozen.get()) return
        app.scanSession.language = language
        app.scanSession.languageEvidence = detection.evidence
        liveLanguage.value = language
    }

    /**
     * Pokémon keeps its Cardmarket EUR. Magic uses the cheapest CardTrader listing
     * for the chosen language when a token is saved; otherwise Scryfall EUR
     * (exact printing, then English same set/number, then cheapest recent print).
     */
    suspend fun proposePrice(
        card: IdentifiedCard,
        language: CardLanguage,
        condition: CardCondition,
        foil: Boolean,
    ): IdentifiedCard = com.scantrader.app.data.catalog.MarketPrice.propose(
        card = card,
        language = language,
        condition = condition,
        foil = foil,
        hasCardTraderToken = app.secrets.hasCardTraderToken(),
        cardTraderPrices = app.cardTraderPrices,
        scryfallEur = app.scryfallEur,
        englishScryfallId = { set, number ->
            runCatching { app.scryfall.cardBySetAndNumber(set, number).id }.getOrNull()
        },
    )

    fun setCondition(condition: CardCondition) {
        app.scanSession.condition = condition
        viewModelScope.launch { app.prefs.setCondition(condition) }
    }

    fun save(
        card: IdentifiedCard,
        collectionId: Long,
        quantity: Int,
        language: CardLanguage,
        condition: CardCondition,
        foil: Boolean,
        onDone: () -> Unit,
    ) {
        if (saving.value) return
        languageFrozen.set(true)
        viewModelScope.launch {
            saving.value = true
            try {
                val rowId = app.repository.saveCard(collectionId, card, quantity, language, condition, foil)
                app.tracker.cardSaved(card, quantity, language, condition, foil, rowId) // al DLS Tracker, poi Cardtrader
                app.scanSession.pendingAutoSave = null
                app.scanSession.noteSaved(
                    com.scantrader.app.scan.LastSavedCard(
                        name = card.name,
                        setCode = card.setCode,
                        collectorNumber = card.collectorNumber,
                        languageLabel = language.label,
                        language = language,
                        savedAtMs = System.currentTimeMillis(),
                        identityKey = card.identityKey(),
                        entryId = rowId,
                        collectionId = collectionId,
                        quantity = quantity.coerceAtLeast(1),
                    ),
                )
                app.scanSession.targetCollectionId = collectionId
                app.scanSession.language = language
                app.scanSession.condition = condition
                app.prefs.setLanguage(language)
                app.prefs.setCondition(condition)
                onDone()
            } finally {
                saving.value = false
            }
        }
    }

    companion object {
        fun factory(app: ScanTraderApp) = factoryOf { ConfirmViewModel(app) }
    }
}

/**
 * Runs printed-language detection for manual confirm and autoscan.
 * A confident result is stored on the session so the confirm dropdown and
 * timed auto-save both start on that language. Logcat: `ScanTrader lang:`.
 */
private fun ScanTraderApp.explainLocalLanguage(
    card: IdentifiedCard,
): com.scantrader.app.data.catalog.CardLanguageDetector.Detection {
    val ocrName = scanSession.parsed?.nameGuess
    val ocrText = scanSession.ocrText
    val token = if (card.game == Game.MTG) scanSession.parsed?.let { it.collectorLang ?: it.printedLang } else null
    return languageResolver.explainLocal(card, ocrName, ocrText, token)
}

private suspend fun ScanTraderApp.detectLanguagePrinted(
    card: IdentifiedCard,
): com.scantrader.app.data.catalog.CardLanguageDetector.Detection? {
    if (!prefs.currentDefaults().detectCardLanguage) return null
    val local = explainLocalLanguage(card)
    if (local.language != null) return local
    val ocrName = scanSession.parsed?.nameGuess
    val ocrText = scanSession.ocrText
    val token = if (card.game == Game.MTG) scanSession.parsed?.let { it.collectorLang ?: it.printedLang } else null
    val detection = try {
        languageResolver.explainPrinted(card, ocrName, ocrText, token)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Throwable) {
        com.scantrader.app.scan.ScanDebug.w("lang: failed", error)
        return null
    }
    val published = com.scantrader.app.data.catalog.CardLanguageDetector.retainConfident(
        scanSession.language,
        detection,
    )
    com.scantrader.app.scan.ScanDebug.d(published.logLine())
    return published
}

inline fun <reified VM : ViewModel> factoryOf(crossinline create: () -> VM): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
    }
