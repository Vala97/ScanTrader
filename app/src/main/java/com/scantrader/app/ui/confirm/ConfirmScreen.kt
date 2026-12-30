package com.scantrader.app.ui.confirm

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scantrader.app.scan.ScanDebug
import com.scantrader.app.data.catalog.ListingAverage
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.IdentifiedCard
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.scantrader.app.ui.ConfirmViewModel
import com.scantrader.app.ui.components.CardImage
import com.scantrader.app.ui.components.SimpleDropdown
import com.scantrader.app.scan.AutoScanQuick
import com.scantrader.app.ui.theme.scanTraderAppBarColors
import com.scantrader.app.vision.MatchFusion
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmScreen(
    viewModel: ConfirmViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val candidates by viewModel.candidates.collectAsStateWithLifecycle()
    val printings by viewModel.printings.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    val defaults by viewModel.defaults.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val searchError by viewModel.searchError.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf(viewModel.parsed?.nameGuess.orEmpty()) }
    val selectedState = remember { mutableStateOf<IdentifiedCard?>(null) }
    var selected by selectedState
    val quantityState = remember { mutableIntStateOf(1) }
    var quantity by quantityState
    var languageTouched by remember { mutableStateOf(false) }
    val languageState = remember {
        mutableStateOf(
            com.scantrader.app.data.catalog.CardLanguageDetector.confirmLanguage(
                detection = viewModel.pendingLanguage,
                session = viewModel.sessionLanguage,
                fallback = defaults.language,
            ),
        )
    }
    var language by languageState
    val conditionState = remember {
        mutableStateOf(viewModel.sessionCondition ?: defaults.condition)
    }
    var condition by conditionState
    val foilState = remember { mutableStateOf(false) }
    var foil by foilState
    // Riftbound: Rara, Epica, Leggendaria, Showcase e Alternate Art esistono solo foil
    val riftboundAlwaysFoil = selected?.let {
        it.game == com.scantrader.app.data.model.Game.RIFTBOUND &&
            com.scantrader.app.data.catalog.RiftboundCatalog.alwaysFoil(it.rarity)
    } == true
    LaunchedEffect(selected?.identityKey()) {
        val card = selected
        if (card != null && card.game == com.scantrader.app.data.model.Game.RIFTBOUND) {
            foil = com.scantrader.app.data.catalog.RiftboundCatalog.alwaysFoil(card.rarity)
        }
    }
    val collectionIdState = remember { mutableStateOf(viewModel.preferredCollectionId) }
    var collectionId by collectionIdState
    val scanIdentity = listOf(
        viewModel.autoMatchCardKey,
        viewModel.parsed?.nameGuess,
        viewModel.parsed?.collectorNumber,
        viewModel.parsed?.setCode,
    ).joinToString("|")
    val autoSaveCancelledState = remember(scanIdentity) { mutableStateOf(false) }
    // una versione toccata a mano resta quella scelta: la carta dell'autoscan non la sostituisce piu'
    val userPickedState = remember(scanIdentity) { mutableStateOf(false) }
    val secondsLeftState = remember(scanIdentity) { mutableIntStateOf(0) }
    val autoSaveOfferedState = remember { mutableStateOf(false) }
    val autoSaveCancelled = autoSaveCancelledState.value
    var secondsLeft by secondsLeftState
    val autoMatch = viewModel.autoMatch
    val gatedKey = viewModel.autoMatchCardKey
    val selectedKey = selected?.identityKey()
    val selectedMatchesGate = gatedKey == null || selectedKey == null || gatedKey == selectedKey
    val minConfidence = defaults.autoSaveConfidencePercent / 100f
    val openedWithAutoScan = remember { viewModel.fromAutoScan }
    val fromAutoScan = AutoScanQuick.modeForCard(
        setting = viewModel.fromAutoScan,
        openedWith = openedWithAutoScan,
        confirmOpen = true,
    )
    val autoSaveOffered = fromAutoScan &&
        defaults.autoSaveWaitSeconds > 0 &&
        MatchFusion.allowsAutoSave(autoMatch, minConfidence)
    autoSaveOfferedState.value = autoSaveOffered
    val saveLabels = AutoSaveControl.present(
        offered = autoSaveOffered,
        cancelled = autoSaveCancelled,
        selectedMatchesGate = selectedMatchesGate,
        secondsLeft = secondsLeft,
        saving = saving,
    )
    val autoSaveArmed = saveLabels.armed
    val matchNote = autoMatch?.let { decision ->
        MatchFusion.confirmNoteForDisplay(
            MatchFusion.confirmMatchNote(
                decision = decision,
                fromAutoScan = fromAutoScan,
                autoSaveWaitSeconds = defaults.autoSaveWaitSeconds,
                selectedMatchesGate = selectedMatchesGate,
                autoSaveCancelled = autoSaveCancelled,
                minConfidence = minConfidence,
            ),
            showDebug = defaults.showDebugInfo,
        )
    }

    fun cancelAutoSave(gesture: AutoSaveControl.Gesture) {
        if (!AutoSaveControl.onUserInteraction(autoSaveOfferedState.value, gesture)) return
        if (!autoSaveCancelledState.value) {
            ScanDebug.d("autosave: cancelled(${gesture.name.lowercase()})")
        }
        autoSaveCancelledState.value = true
        secondsLeft = 0
    }

    val cancelAutoSaveRef = remember {
        object {
            var block: (AutoSaveControl.Gesture) -> Unit = {}
        }
    }
    cancelAutoSaveRef.block = { gesture -> cancelAutoSave(gesture) }

    fun doSave() {
        val card = selected ?: return
        if (!ConfirmSelection.canSave(card, viewModel.candidates.value, viewModel.printings.value)) return
        val target = collectionId ?: return
        cancelAutoSave(AutoSaveControl.Gesture.TAP)
        viewModel.save(card, target, quantity, language, condition, foil, onSaved)
    }

    LaunchedEffect(Unit) { viewModel.reload() }
    val printingsTitle = (selected?.catalogName?.takeIf { it.isNotBlank() } ?: selected?.name)
        ?: (candidates.firstOrNull()?.catalogName?.takeIf { it.isNotBlank() } ?: candidates.firstOrNull()?.name)
    val printingsGame = selected?.game ?: candidates.firstOrNull()?.game
    LaunchedEffect(printingsTitle, printingsGame) {
        viewModel.loadMtgPrintings(selected ?: candidates.firstOrNull())
    }
    LaunchedEffect(defaults) {
        condition = viewModel.sessionCondition ?: defaults.condition
        if (!languageTouched && !defaults.detectCardLanguage) {
            language = viewModel.sessionLanguage ?: defaults.language
        }
    }
    val languageDetectUi = remember { mutableStateOf<LanguageDetectUi?>(null) }
    // Magic card whose language the scan could not read: never auto-saved.
    val languageBlockedKey = remember { mutableStateOf<String?>(null) }
    val shownKey = selected?.identityKey()
    LaunchedEffect(selected?.identityKey(), defaults.detectCardLanguage) {
        if (languageTouched || !defaults.detectCardLanguage) {
            languageDetectUi.value = null
            return@LaunchedEffect
        }
        val card = selected ?: return@LaunchedEffect
        val locked = viewModel.autoMatchCardKey
        if (locked != null && card.identityKey() != locked) return@LaunchedEffect
        languageDetectUi.value = LanguageDetectUi(LanguageDetectStatus.Analyzing)
        val verdict = viewModel.detectCardLanguage(card)
        autoSaveCancelledState.value = AutoSaveControl.onProgrammaticUpdate(
            autoSaveCancelledState.value,
            AutoSaveControl.Program.DETECTED_LANGUAGE,
        )
        language = verdict.language
        languageDetectUi.value = LanguageDetectUi.fromVerdict(verdict)
        if (AutoSaveCommit.languageBlocksAutoSave(card.game, detectEnabled = true, recognized = verdict.recognized)) {
            languageBlockedKey.value = card.identityKey()
            if (!autoSaveCancelledState.value) ScanDebug.d("autosave: blocked (lingua non riconosciuta)")
            autoSaveCancelledState.value = true
            secondsLeft = 0
        } else if (languageBlockedKey.value == card.identityKey()) {
            languageBlockedKey.value = null
        }
    }
    val liveLanguage by viewModel.liveLanguage.collectAsStateWithLifecycle()
    LaunchedEffect(liveLanguage, shownKey) {
        if (languageTouched || !defaults.detectCardLanguage) return@LaunchedEffect
        val late = liveLanguage ?: return@LaunchedEffect
        if (language == late && languageDetectUi.value?.status == LanguageDetectStatus.Recognized) {
            return@LaunchedEffect
        }
        autoSaveCancelledState.value = AutoSaveControl.onProgrammaticUpdate(
            autoSaveCancelledState.value,
            AutoSaveControl.Program.DETECTED_LANGUAGE,
        )
        language = late
        languageDetectUi.value = LanguageDetectUi(LanguageDetectStatus.Recognized, late)
    }
    LaunchedEffect(selected?.identityKey(), language, condition, foil) {
        val card = selected ?: return@LaunchedEffect
        val priced = viewModel.refreshPrice(card, language, condition, foil)
        autoSaveCancelledState.value = AutoSaveControl.onProgrammaticUpdate(
            autoSaveCancelledState.value,
            AutoSaveControl.Program.PRICE,
        )
        val changed = priced.priceEur != card.priceEur ||
            priced.priceEurFoil != card.priceEurFoil ||
            priced.priceUsd != card.priceUsd ||
            priced.priceSource != card.priceSource ||
            priced.priceCurrency != card.priceCurrency ||
            priced.finish != card.finish ||
            priced.tcgplayerId != card.tcgplayerId ||
            priced.releasedAt != card.releasedAt
        if (changed) selected = priced
    }
    val lockedNow = viewModel.autoMatchCardKey
    val preferredNow = candidates.firstOrNull { lockedNow != null && it.identityKey() == lockedNow }
        ?: candidates.firstOrNull()
        ?: viewModel.pendingAutoSave?.takeIf { candidates.isEmpty() }
    val lockedMismatchNow = lockedNow != null && !userPickedState.value &&
        selected?.identityKey() != lockedNow &&
        preferredNow?.identityKey() == lockedNow
    // Follow the live list in this frame, unless the user already picked a
    // printing (including one that only exists in the expanded list).
    if (
        ConfirmSelection.shouldFollowLiveList(
            selected = selected,
            preferred = preferredNow,
            candidates = candidates,
            printings = printings,
            userPicked = userPickedState.value,
            lockedMismatch = lockedMismatchNow,
        )
    ) {
        selected = preferredNow
    }
    LaunchedEffect(collections, viewModel.preferredCollectionId) {
        val preferred = viewModel.preferredCollectionId
        val currentStillValid = collectionId != null && collections.any { it.id == collectionId }
        if (currentStillValid) return@LaunchedEffect
        collectionId = when {
            preferred != null && collections.any { it.id == preferred } -> preferred
            else -> collections.firstOrNull()?.id
        }
    }
    val autoSaveScope = rememberCoroutineScope()
    val autoSaveJob = remember { mutableStateOf<Job?>(null) }
    val scheduledMatch = remember { mutableStateOf<String?>(null) }
    val snapshotState = remember { mutableStateOf<IdentifiedCard?>(null) }
    SideEffect {
        val current = selectedState.value ?: viewModel.pendingAutoSave
        if (current != null && autoSaveArmed) {
            snapshotState.value = current
        }
        val card = snapshotState.value
        val wait = defaults.autoSaveWaitSeconds
        val key = card?.identityKey()
        // Armed once is enough. A later frame may clear the gate; the timeout still saves.
        // Language detection runs in parallel and does not delay the countdown.
        if (autoSaveCancelled) return@SideEffect
        if (card == null || key == null || collectionId == null || wait <= 0) return@SideEffect
        if (snapshotState.value?.identityKey() != key) return@SideEffect
        val claim = AutoSaveSchedule.claim(scheduledMatch.value, key)
        if (!claim.start) return@SideEffect
        scheduledMatch.value = claim.activeKey
        autoSaveJob.value?.cancel()
        autoSaveJob.value = autoSaveScope.launch {
            val pause = AutoSaveSchedule.postConfirmDelayMs(wait)
            ScanDebug.d("autosave: scheduled ${pause}ms")
            var leftMs = pause
            while (leftMs > 0) {
                if (autoSaveCancelledState.value) return@launch
                val shownNow = selectedState.value?.identityKey()
                if (shownNow != null && shownNow != key) return@launch
                secondsLeftState.intValue = ((leftMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                val slice = minOf(100L, leftMs)
                delay(slice)
                leftMs -= slice
            }
            if (autoSaveCancelledState.value) return@launch
            secondsLeftState.intValue = 0
            // Magic: the language must be read off the card before an auto-save.
            if (card.game == com.scantrader.app.data.model.Game.MTG && defaults.detectCardLanguage) {
                var settle = 0L
                while (languageDetectUi.value?.status == LanguageDetectStatus.Analyzing &&
                    settle < AutoSaveSchedule.LANGUAGE_WAIT_CAP_MS
                ) {
                    delay(50)
                    settle += 50
                }
                val status = languageDetectUi.value?.status
                if (languageBlockedKey.value == key ||
                    status == LanguageDetectStatus.Analyzing ||
                    status == LanguageDetectStatus.Unrecognized
                ) {
                    ScanDebug.d("autosave: blocked (lingua non riconosciuta)")
                    autoSaveCancelledState.value = true
                    return@launch
                }
            }
            val target = collectionIdState.value
            val shown = selectedState.value?.identityKey()
            val pickedOther = userPickedState.value && shown != null && shown != key
            if (AutoSaveCommit.shouldCommit(
                    cancelled = autoSaveCancelledState.value,
                    saving = viewModel.saving.value,
                    targetPresent = target != null,
                    scheduledKey = key,
                    selectedKey = shown,
                    userPickedOther = pickedOther,
                ) && target != null
            ) {
                ScanDebug.d("autosave: saved")
                viewModel.save(
                    card,
                    target,
                    quantityState.intValue,
                    languageState.value,
                    conditionState.value,
                    foilState.value,
                    onSaved,
                )
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { autoSaveJob.value?.cancel() }
    }

    val pokemonCard = selected?.game == com.scantrader.app.data.model.Game.POKEMON
    val priceLine = selected?.let { card ->
        ListingAverage.display(
            eur = card.priceEur,
            eurFoil = if (pokemonCard) null else card.priceEurFoil,
            source = card.priceSource,
            foil = foil && !pokemonCard,
        )
    }
    val canSave = selected != null && collectionId != null && !saving
    val saveLabel = saveLabels.saveButtonLabel

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = scanTraderAppBarColors(),
                title = {
                    Column {
                        Text(selected?.name ?: "Cerca carta")
                        selected?.let { card ->
                            Text(
                                "${card.setCode.uppercase()} · ${card.collectorNumber}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        cancelAutoSave(AutoSaveControl.Gesture.TAP)
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
        bottomBar = {
            ConfirmSaveBar(
                label = saveLabel,
                enabled = canSave,
                missingCollection = selected != null && collectionId == null,
                statusText = saveLabels.statusLabel,
                onSave = { doSave() },
            )
        },
    ) { padding ->
        val cancelOnScroll = remember(autoSaveCancelledState, autoSaveOfferedState, secondsLeftState) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && (available.x != 0f || available.y != 0f)) {
                        cancelAutoSaveRef.block(AutoSaveControl.Gesture.SCROLL)
                    }
                    return Offset.Zero
                }
            }
        }
        // The camera preview is under this sheet. A tap on it must not cancel.
        // Only the result card and the buttons do.
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .nestedScroll(cancelOnScroll),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!viewModel.errorMessage.isNullOrBlank()) {
                item { Text(viewModel.errorMessage!!) }
            }
            matchNote?.let { note ->
                item { MatchNote(note) }
            }

            selected?.let { current ->
                item {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!languageTouched) {
                            languageDetectUi.value?.let { detect ->
                                Text(
                                    detect.label(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        CardImage(
                            url = current.imageUrl,
                            contentDescription = current.name,
                            modifier = Modifier
                                .width(200.dp)
                                .height(280.dp)
                                .clickable { cancelAutoSave(AutoSaveControl.Gesture.CANDIDATE) },
                            contentScale = ContentScale.Fit,
                        )
                        Text(current.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${current.setName} (${current.setCode.uppercase()}) · ${current.collectorNumber}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (defaults.showDebugInfo) {
                            current.confidenceLabel()?.let { pct ->
                                val visual = current.visualScore?.let { v -> " · arte ${(v * 100).toInt()}%" }.orEmpty()
                                Text(
                                    "Match $pct$visual",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Text(
                            text = priceLine?.let { "Miglior prezzo: $it" } ?: "Miglior prezzo: n/d",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable { cancelAutoSave(AutoSaveControl.Gesture.PRICE) },
                        )
                        if (priceLine != null &&
                            com.scantrader.app.data.catalog.PriceSource.ignoresCondition(current.priceSource)
                        ) {
                            Text(
                                "Uguale per ogni condizione",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (current.game != com.scantrader.app.data.model.Game.POKEMON &&
                            !foil &&
                            !current.priceEurFoil.isNullOrBlank()
                        ) {
                            Text(
                                "Foil: €${current.priceEurFoil}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                item {
                    if (collections.isNotEmpty()) {
                        SimpleDropdown(
                            label = "Collezione",
                            options = collections,
                            selected = collections.firstOrNull { it.id == collectionId } ?: collections.first(),
                            onSelect = {
                                cancelAutoSave(AutoSaveControl.Gesture.FIELD)
                                collectionId = it.id
                            },
                            labelOf = { it.name },
                        )
                    }
                }
                item {
                    SimpleDropdown(
                        label = "Lingua",
                        options = CardLanguage.entries.toList(),
                        selected = language,
                        onSelect = {
                            cancelAutoSave(AutoSaveControl.Gesture.LANGUAGE)
                            languageTouched = true
                            languageDetectUi.value = null
                            language = it
                            viewModel.setLanguage(it)
                        },
                        labelOf = { it.label },
                    )
                }
                item {
                    SimpleDropdown(
                        label = "Condizione",
                        options = CardCondition.entries.toList(),
                        selected = condition,
                        onSelect = {
                            cancelAutoSave(AutoSaveControl.Gesture.CONDITION)
                            condition = it
                            viewModel.setCondition(it)
                        },
                        labelOf = { it.label },
                    )
                }
                if (current.game.foilChoice) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (riftboundAlwaysFoil) "Foil · sempre (${selected?.rarity})" else "Foil / holo")
                            Switch(
                                checked = foil,
                                enabled = !riftboundAlwaysFoil,
                                onCheckedChange = {
                                    cancelAutoSave(AutoSaveControl.Gesture.FOIL)
                                    foil = it
                                },
                            )
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            cancelAutoSave(AutoSaveControl.Gesture.QUANTITY)
                            if (quantity > 1) quantity -= 1
                        }) {
                            Icon(Icons.Default.Remove, contentDescription = "Meno")
                        }
                        Text("Quantità $quantity", modifier = Modifier.padding(horizontal = 8.dp))
                        IconButton(onClick = {
                            cancelAutoSave(AutoSaveControl.Gesture.QUANTITY)
                            quantity += 1
                        }) {
                            Icon(Icons.Default.Add, contentDescription = "Più")
                        }
                    }
                }
            }

            item {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(
                    "Cerca / cambia stampa",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        cancelAutoSave(AutoSaveControl.Gesture.FIELD)
                        query = it
                    },
                    label = { Text("Cerca per nome") },
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = {
                        val parsed = viewModel.parsed
                        Text(
                            "OCR: ${parsed?.nameGuess ?: "—"} · n° ${parsed?.collectorNumber ?: "—"} · set ${parsed?.setCode ?: "—"}",
                        )
                    },
                )
            }
            item {
                Button(
                    onClick = {
                        cancelAutoSave(AutoSaveControl.Gesture.FIELD)
                        viewModel.search(query)
                    },
                    enabled = query.isNotBlank() && !searching,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (searching) "Ricerca…" else "Cerca nel catalogo") }
            }
            val displayed = if (printings.isNotEmpty()) printings else candidates
            searchError?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error) }
            }
            if (displayed.isEmpty() && searchError == null) {
                item { Text("Nessun candidato. Controlla il nome, il set o il numero collezionista.") }
            }
            items(displayed, key = { candidateKey(it) }) { card ->
                val isSelected = sameCard(selected, card)
                ElevatedCard(
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isSelected) {
                                Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)
                            } else {
                                Modifier
                            },
                        )
                        .clickable {
                            cancelAutoSave(AutoSaveControl.Gesture.CANDIDATE)
                            userPickedState.value = true
                            selected = card
                        },
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardImage(
                            url = card.imageUrl,
                            contentDescription = card.name,
                            modifier = Modifier.size(72.dp, 100.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(card.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                buildString {
                                    append("${card.setName} (${card.setCode.uppercase()}) · ${card.collectorNumber}")
                                    card.releasedAt?.take(4)?.takeIf { it.length == 4 }?.let { year ->
                                        append(" · $year")
                                    }
                                },
                            )
                            val listPrice = card.priceEur
                            if (!listPrice.isNullOrBlank()) {
                                Text(
                                    "€$listPrice",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (defaults.showDebugInfo) {
                                card.confidenceLabel()?.let { pct ->
                                    Text(
                                        "Match $pct",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConfirmSaveBar(
    label: String,
    enabled: Boolean,
    missingCollection: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    statusText: String? = null,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp, modifier = modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (!statusText.isNullOrBlank()) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (missingCollection) {
                Text(
                    "Nessuna collezione disponibile. Creane una dalla home.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Button(
                onClick = onSave,
                enabled = enabled,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .semantics { contentDescription = "Salva in collezione" },
            ) {
                Icon(Icons.Filled.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
        }
    }
}

@Composable
private fun MatchNote(note: MatchFusion.ConfirmMatchNote) {
    val (container, content) = when (note.tone) {
        MatchFusion.ConfirmMatchTone.AUTO_SAVE ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        MatchFusion.ConfirmMatchTone.CONFIRM ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        MatchFusion.ConfirmMatchTone.BLOCKED ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    }
    Surface(
        color = container,
                    shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(note.title, fontWeight = FontWeight.SemiBold, color = content)
            Text(note.body, style = MaterialTheme.typography.bodyMedium, color = content)
        }
    }
}

private fun sameCard(a: IdentifiedCard?, b: IdentifiedCard?): Boolean {
    if (a == null || b == null) return false
    return a.setCode == b.setCode &&
        a.collectorNumber == b.collectorNumber &&
        a.name == b.name &&
        (a.scryfallId ?: "") == (b.scryfallId ?: "")
}

private fun candidateKey(card: IdentifiedCard): String =
    listOf(
        card.scryfallId.orEmpty(),
        card.setCode,
        card.collectorNumber,
        card.name,
        card.imageUrl.orEmpty(),
    ).joinToString("|")
