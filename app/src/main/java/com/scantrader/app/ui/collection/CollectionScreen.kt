package com.scantrader.app.ui.collection

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scantrader.app.data.catalog.ListingAverage
import com.scantrader.app.data.db.CardPrice
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.repo.RenameCollection
import com.scantrader.app.ui.CollectionViewModel
import com.scantrader.app.ui.home.RenameCollectionDialog
import com.scantrader.app.ui.components.CardImage
import com.scantrader.app.ui.components.SimpleDropdown
import com.scantrader.app.ui.theme.scanTraderAppBarColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CollectionScreen(
    viewModel: CollectionViewModel,
    onBack: () -> Unit,
    onScan: () -> Unit,
    initialEditId: Long? = null,
    returnToScan: Boolean = false,
    editCopies: Int = 1,
) {
    val collection by viewModel.collection.collectAsStateWithLifecycle()
    val cards by viewModel.cards.collectAsStateWithLifecycle()
    val exporting by viewModel.exporting.collectAsStateWithLifecycle()
    val browser by viewModel.browser.collectAsStateWithLifecycle()
    val priceRefresh by viewModel.priceRefresh.collectAsStateWithLifecycle()
    val moveTargets by viewModel.moveTargets.collectAsStateWithLifecycle()
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var moveMessage by remember { mutableStateOf<String?>(null) }
    var pickingMove by remember { mutableStateOf(false) }
    var confirmingMove by remember { mutableStateOf<MoveConfirm?>(null) }
    val context = LocalContext.current
    val title = collection?.name ?: "Collezione"
    // A friend's collection: look only. No edit, move, scan, CSV, tracker or price refresh.
    val readOnly = collection?.isFriend == true
    val interests by viewModel.interests.collectAsStateWithLifecycle()
    var editingId by remember { mutableStateOf<Long?>(null) }
    var previewId by remember { mutableStateOf<Long?>(null) }
    var openedInitialEdit by rememberSaveable { mutableStateOf(false) }
    var leaveScanEditor by rememberSaveable(returnToScan, initialEditId) {
        mutableStateOf(returnToScan && initialEditId != null)
    }
    var copySession by remember { mutableStateOf<CopySession?>(null) }
    var missingCopy by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    fun closeEditor() {
        val leave = leaveScanEditor
        leaveScanEditor = false
        editingId = null
        copySession = null
        if (leave) onBack()
    }
    fun applyCopyEdit(result: com.scantrader.app.data.repo.SingleCopyEditResult) {
        when (result) {
            com.scantrader.app.data.repo.SingleCopyEditResult.Missing -> {
                editingId = null
                copySession = null
                missingCopy = true
            }
            com.scantrader.app.data.repo.SingleCopyEditResult.Removed -> closeEditor()
            is com.scantrader.app.data.repo.SingleCopyEditResult.Saved -> {
                editingId = result.hostId
                copySession = CopySession(result.hostId, result.ownedQuantity)
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(initialEditId, returnToScan) {
        if (openedInitialEdit || initialEditId == null || !returnToScan) return@LaunchedEffect
        openedInitialEdit = true
        val row = viewModel.cardInCollection(initialEditId)
        val owned = editCopies.coerceAtLeast(1)
        if (row == null || row.quantity <= 0) {
            missingCopy = true
        } else {
            editingId = row.id
            copySession = CopySession(row.id, owned.coerceAtMost(row.quantity))
        }
    }
    androidx.compose.runtime.LaunchedEffect(cards, initialEditId, collection) {
        if (openedInitialEdit || initialEditId == null || cards.isEmpty() || returnToScan) return@LaunchedEffect
        val owner = collection ?: return@LaunchedEffect
        openedInitialEdit = true
        if (cards.any { it.id == initialEditId }) {
            if (owner.isFriend) previewId = initialEditId else editingId = initialEditId
        }
    }
    // giochi ed espansioni chiusi a mano (restano chiusi girando il telefono)
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    // "Manda al tracker": copie non ancora mandate (le carte salvate dopo il collegamento partono gia' da sole)
    val tracker = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.scantrader.app.ScanTraderApp).tracker
    val mirrorCollection = tracker.mirrorId != null && tracker.mirrorId == collection?.id
    val trackerScope = androidx.compose.runtime.rememberCoroutineScope()
    var askSend by remember { mutableStateOf(false) }
    var toSend by remember { mutableStateOf(0) }
    var sendMsg by remember { mutableStateOf<String?>(null) }
    if (askSend) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askSend = false },
            title = { Text("Manda al DLS Tracker") },
            text = {
                Text(
                    sendMsg ?: if (toSend == 0) "Tutte le carte di questa collezione sono già state mandate al tracker."
                    else "$toSend copie non ancora mandate. Arrivano nel tuo registro e dopo 10 minuti su Cardtrader, con le tue Regole prezzi; nel frattempo puoi toglierle dal tracker.\n\nSe le hai già caricate su Cardtrader in un altro modo (file CSV), non mandarle: verrebbero aggiunte di nuovo."
                )
            },
            confirmButton = {
                if (toSend > 0 && sendMsg == null) {
                    androidx.compose.material3.TextButton(onClick = {
                        val id = collection?.id ?: return@TextButton
                        trackerScope.launch { sendMsg = runCatching { "Mandate ${tracker.sendCollection(id)} copie al tracker." }.getOrElse { it.message ?: "Invio non riuscito." } }
                    }) { Text("Manda $toSend copie") }
                } else androidx.compose.material3.TextButton(onClick = { askSend = false }) { Text("OK") }
            },
            dismissButton = { if (toSend > 0 && sendMsg == null) androidx.compose.material3.TextButton(onClick = { askSend = false }) { Text("Annulla") } },
        )
    }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var renameError by remember { mutableStateOf<String?>(null) }
    val liveEditing = cards.firstOrNull { it.id == editingId }
    var heldEditing by remember { mutableStateOf<CardEntryEntity?>(null) }
    if (liveEditing != null) heldEditing = liveEditing
    if (editingId == null) heldEditing = null
    val editing = liveEditing ?: heldEditing?.takeIf { editingId != null }
    val preview = cards.firstOrNull { it.id == previewId }
    val sections = browser.result.sections
    val gridState = rememberLazyGridState()
    val gridRows = remember(browser.result, browser.controls.sort, collapsed) {
        collectionGridRows(browser.result, browser.controls.sort, collapsed)
    }
    val gridCardCount = remember(gridRows) { gridRows.count { it is CollectionGridRow.Card } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        title,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                            onLongClick = {
                                if (!readOnly) {
                                    renameError = null
                                    renaming = true
                                }
                            },
                        ),
                    )
                },
                colors = scanTraderAppBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
                actions = {
                    if (!readOnly) {
                    if (tracker.linked) {
                        IconButton(onClick = {
                            val id = collection?.id ?: return@IconButton
                            trackerScope.launch { toSend = tracker.unsent(id).sumOf { it.second }; sendMsg = null; askSend = true }
                        }, enabled = collection != null) {
                            Icon(Icons.Default.ShoppingCart, contentDescription = "Manda al DLS Tracker")
                        }
                    }
                    if (!mirrorCollection) {
                        TextButton(onClick = {
                            if (selecting) {
                                selecting = false
                                selected = emptySet()
                                pickingMove = false
                                confirmingMove = null
                            } else {
                                selecting = true
                            }
                        }) {
                            Text(if (selecting) "Annulla" else "Seleziona")
                        }
                    }
                    IconButton(
                        onClick = { viewModel.share(context) },
                        enabled = cards.isNotEmpty() && !exporting,
                    ) {
                        Icon(Icons.Default.Share, contentDescription = "Esporta un CSV per gioco")
                    }
                    IconButton(onClick = onScan) {
                        Icon(Icons.Default.CameraAlt, contentDescription = "Scan")
                    }
                    }
                },
            )
        },
    ) { padding ->
        if (cards.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Nessuna carta", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (readOnly) "Questa collezione condivisa non ha carte." else "Scansiona o cerca per aggiungere.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding(),
            ) {
                CollectionBrowseBar(
                    browser = browser,
                    onQuery = viewModel::setQuery,
                    onToggleFilters = { viewModel.setFiltersOpen(!browser.controls.filtersOpen) },
                    onToggleSet = viewModel::toggleSet,
                    onToggleLanguage = viewModel::toggleLanguage,
                    onToggleCondition = viewModel::toggleCondition,
                    onToggleFoil = viewModel::toggleFoil,
                    onSort = viewModel::setSort,
                    onClear = viewModel::clearBrowse,
                    priceRefresh = priceRefresh,
                    onRefreshPrices = viewModel::refreshCollectionPrices,
                    snapshotNote = collection?.takeIf { it.isFriend }?.let { friend ->
                        "Collezione di ${friend.sharerName ?: friend.name} del " +
                            "${com.scantrader.app.ui.home.friendDate(friend.createdAt)}: " +
                            "prezzi di quel giorno, non aggiornati e non sommati alle tue collezioni."
                    },
                )
                if (selecting) {
                    SelectionBar(
                        selected = selected,
                        cards = cards,
                        visibleIds = sections.flatMap { it.cards }.map { it.id }.toSet(),
                        onSelectVisible = { ids -> selected = CollectionSelection.selectVisible(selected, ids) },
                        onDeselectVisible = { ids -> selected = CollectionSelection.deselectVisible(selected, ids) },
                        onMove = { pickingMove = true },
                        onDelete = { confirmingDelete = true },
                    )
                }
                moveMessage?.let { message ->
                    Text(
                        message,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (browser.result.copies == 0) {
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                        Text("Nessuna carta", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Nessun risultato con questi filtri.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val fastScroll = gridCardCount >= CollectionFastScrollMath.MIN_CARDS
                    Box(Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 104.dp),
                            modifier = Modifier.fillMaxSize(),
                            state = gridState,
                            // A long collection keeps the right edge free for the fast-scroll bar.
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                top = 12.dp,
                                bottom = 12.dp,
                                end = if (fastScroll) 12.dp + CollectionFastScrollWidth else 12.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // un'intestazione per gioco, poi le sue espansioni; tutte e due si chiudono toccandole
                            items(
                                gridRows,
                                key = { it.key },
                                span = { row -> if (row is CollectionGridRow.Card) GridItemSpan(1) else GridItemSpan(maxLineSpan) },
                                contentType = { row ->
                                    when (row) {
                                        is CollectionGridRow.GameHeader -> "game"
                                        is CollectionGridRow.SetHeader -> "header"
                                        is CollectionGridRow.Card -> "card"
                                    }
                                },
                            ) { row ->
                                when (row) {
                                    is CollectionGridRow.GameHeader -> GameHeader(row.game, row.copies, open = row.open) {
                                        collapsed = collapsed.toggle(collectionGameCollapseKey(row.game))
                                    }
                                    is CollectionGridRow.SetHeader -> SectionHeader(row.section, open = row.open) {
                                        collapsed = collapsed.toggle(collectionSectionCollapseKey(row.section))
                                    }
                                    is CollectionGridRow.Card -> {
                                        val card = row.card
                                        GalleryTile(
                                            card = card,
                                            selected = if (selecting) card.id in selected else null,
                                            interested = readOnly && card.copyKey in interests,
                                            onClick = {
                                                if (readOnly) {
                                                    previewId = card.id
                                                } else if (selecting) {
                                                    selected = CollectionSelection.toggle(selected, card.id)
                                                } else {
                                                    editingId = card.id
                                                }
                                            },
                                            onLongClick = {
                                                if (selecting) {
                                                    selected = CollectionSelection.toggle(selected, card.id)
                                                } else {
                                                    previewId = card.id
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        CollectionFastScroll(state = gridState, rows = gridRows, cardCount = gridCardCount)
                    }
                }
            }
        }
    }

    if (editing != null && !readOnly) {
        val owned = copySession?.owned
        val shownQuantity = owned ?: editing.quantity
        ModalBottomSheet(
            onDismissRequest = { closeEditor() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            CardEditSheet(
                card = editing,
                quantityShown = shownQuantity,
                showPrice = owned == null || editing.quantity <= owned,
                onPreview = { previewId = editing.id },
                onQuantity = { next ->
                    val session = copySession
                    if (session == null) {
                        viewModel.setQuantity(editing, next) {
                            if (next <= 0) closeEditor()
                        }
                    } else {
                        viewModel.editSingleCopy(
                            hostId = session.hostId,
                            ownedQuantity = session.owned,
                            language = CardLanguage.fromCsvValue(editing.language) ?: CardLanguage.ENGLISH,
                            condition = CardCondition.entries.firstOrNull { it.csvValue == editing.condition }
                                ?: CardCondition.NEAR_MINT,
                            foil = editing.foil,
                            quantity = next,
                            onDone = ::applyCopyEdit,
                        )
                    }
                },
                onCondition = { condition ->
                    val session = copySession
                    if (session == null) viewModel.setCondition(editing, condition)
                    else viewModel.editSingleCopy(
                        hostId = session.hostId,
                        ownedQuantity = session.owned,
                        language = CardLanguage.fromCsvValue(editing.language) ?: CardLanguage.ENGLISH,
                        condition = condition,
                        foil = editing.foil,
                        quantity = session.owned,
                        onDone = ::applyCopyEdit,
                    )
                },
                onLanguage = { language ->
                    val session = copySession
                    if (session == null) viewModel.setLanguage(editing, language)
                    else viewModel.editSingleCopy(
                        hostId = session.hostId,
                        ownedQuantity = session.owned,
                        language = language,
                        condition = CardCondition.entries.firstOrNull { it.csvValue == editing.condition }
                            ?: CardCondition.NEAR_MINT,
                        foil = editing.foil,
                        quantity = session.owned,
                        onDone = ::applyCopyEdit,
                    )
                },
                onFoil = { foil ->
                    val session = copySession
                    if (session == null) viewModel.setFoil(editing, foil)
                    else viewModel.editSingleCopy(
                        hostId = session.hostId,
                        ownedQuantity = session.owned,
                        language = CardLanguage.fromCsvValue(editing.language) ?: CardLanguage.ENGLISH,
                        condition = CardCondition.entries.firstOrNull { it.csvValue == editing.condition }
                            ?: CardCondition.NEAR_MINT,
                        foil = foil,
                        quantity = session.owned,
                        onDone = ::applyCopyEdit,
                    )
                },
                onManualPrice = { raw, onDone ->
                    viewModel.setManualPrice(editing, raw) { saved ->
                        onDone(saved)
                        if (saved && returnToScan) closeEditor()
                    }
                },
                onRefreshPrice = { onDone -> viewModel.refreshAutomaticPrice(editing, onDone) },
                onRestorePrice = { viewModel.setManualPrice(editing, null) },
                onDelete = {
                    val session = copySession
                    if (session == null) {
                        viewModel.delete(editing) { closeEditor() }
                    } else {
                        viewModel.editSingleCopy(
                            hostId = session.hostId,
                            ownedQuantity = session.owned,
                            language = CardLanguage.fromCsvValue(editing.language) ?: CardLanguage.ENGLISH,
                            condition = CardCondition.entries.firstOrNull { it.csvValue == editing.condition }
                                ?: CardCondition.NEAR_MINT,
                            foil = editing.foil,
                            quantity = 0,
                            onDone = ::applyCopyEdit,
                        )
                    }
                },
            )
        }
    }

    // Sopra lo sheet di modifica: tap sulla miniatura o sulla tile apre l'anteprima a tutto schermo.
    if (preview != null) {
        CardPreviewDialog(
            card = preview,
            onDismiss = { previewId = null },
            onEdit = if (readOnly) null else {
                {
                    editingId = preview.id
                    previewId = null
                }
            },
            interested = if (readOnly) preview.copyKey in interests else null,
            onToggleInterest = { viewModel.toggleInterest(preview) },
        )
    }

    if (renaming && collection != null) {
        RenameCollectionDialog(
            initialName = collection?.name.orEmpty(),
            error = renameError,
            onDismiss = {
                renaming = false
                renameError = null
            },
            onConfirm = { name ->
                viewModel.rename(name) { result ->
                    when (result) {
                        RenameCollection.Saved -> {
                            renaming = false
                            renameError = null
                        }
                        RenameCollection.Empty -> renameError = "Inserisci un nome."
                        RenameCollection.Duplicate ->
                            renameError = "Esiste già una collezione con questo nome."
                    }
                }
            },
        )
    }

    if (pickingMove) {
        MoveDestinationDialog(
            targets = moveTargets,
            onDismiss = { pickingMove = false },
            onPick = { id, name ->
                pickingMove = false
                confirmingMove = MoveConfirm(
                    destinationId = id,
                    destinationName = name,
                    quantities = CollectionSelection.defaultQuantities(selected, cards),
                )
            },
        )
    }
    confirmingMove?.let { draft ->
        MoveQuantityDialog(
            draft = draft,
            cards = cards,
            onDismiss = { confirmingMove = null },
            onConfirm = { quantities ->
                confirmingMove = null
                viewModel.moveSelected(
                    destinationId = draft.destinationId,
                    newCollectionName = if (draft.destinationId == null) draft.destinationName else null,
                    quantities = quantities,
                ) { result ->
                    moveMessage = when (result.kind) {
                        com.scantrader.app.data.repo.MoveCardsKind.Moved ->
                            "Spostate ${result.copies} copie."
                        com.scantrader.app.data.repo.MoveCardsKind.NothingToMove ->
                            "Nessuna carta spostata."
                        com.scantrader.app.data.repo.MoveCardsKind.MissingDestination ->
                            "Collezione non trovata. Nessuna carta è stata spostata."
                        com.scantrader.app.data.repo.MoveCardsKind.EmptyName ->
                            "Inserisci un nome. Nessuna carta è stata spostata."
                        com.scantrader.app.data.repo.MoveCardsKind.MirrorBlocked ->
                            "La collezione Cardtrader segue il tracker e non si può spostare."
                        com.scantrader.app.data.repo.MoveCardsKind.SameCollection ->
                            "Scegli un'altra collezione. Nessuna carta è stata spostata."
                    }
                    if (result.kind == com.scantrader.app.data.repo.MoveCardsKind.Moved) {
                        selecting = false
                        selected = emptySet()
                    }
                }
            },
        )
    }
    if (confirmingDelete) {
        val count = CollectionSelection.count(
            selected,
            cards,
            sections.flatMap { it.cards }.map { it.id }.toSet(),
        )
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Elimina") },
            text = { Text(CollectionSelection.deleteConfirm(count)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        viewModel.deleteSelected(selected) { result ->
                            if (result.rows > 0) {
                                selecting = false
                                selected = emptySet()
                                moveMessage = if (result.copies == 1) {
                                    "Eliminata 1 copia."
                                } else {
                                    "Eliminate ${result.copies} copie."
                                }
                            }
                        }
                    },
                    enabled = count.rows > 0,
                ) { Text("Elimina") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Annulla") }
            },
        )
    }
    if (missingCopy) {
        AlertDialog(
            onDismissRequest = {
                missingCopy = false
                if (returnToScan) onBack()
            },
            title = { Text("Copia non trovata") },
            text = { Text(CollectionSelection.MISSING_COPY) },
            confirmButton = {
                TextButton(onClick = {
                    missingCopy = false
                    if (returnToScan) onBack()
                }) { Text("OK") }
            },
        )
    }
}

@Composable
private fun CollectionBrowseBar(
    browser: CollectionBrowser,
    onQuery: (String) -> Unit,
    onToggleFilters: () -> Unit,
    onToggleSet: (String) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onToggleCondition: (String) -> Unit,
    onToggleFoil: (Boolean) -> Unit,
    onSort: (CollectionSort) -> Unit,
    onClear: () -> Unit,
    priceRefresh: com.scantrader.app.ui.PriceRefreshState,
    onRefreshPrices: () -> Unit,
    /** Friend's snapshot: shown instead of «Aggiorna prezzi». */
    snapshotNote: String? = null,
) {
    val controls = browser.controls
    Column(
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = controls.query,
                onValueChange = onQuery,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Cerca nome o espansione") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (controls.query.isEmpty()) {
                    null
                } else {
                    {
                        IconButton(onClick = { onQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancella ricerca")
                        }
                    }
                },
            )
            BadgedBox(
                badge = {
                    if (controls.filtersActive) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary)
                    }
                },
            ) {
                IconButton(onClick = onToggleFilters) {
                    Icon(
                        Icons.Default.FilterList,
                        contentDescription = if (controls.filtersOpen) "Nascondi filtri" else "Mostra filtri",
                        tint = if (controls.filtersOpen || controls.filtersActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        if (controls.filtersOpen) {
            if (browser.sets.isNotEmpty()) {
                FilterChipRow(
                    title = "Espansione",
                    choices = browser.sets,
                    selected = controls.sets,
                    onToggle = onToggleSet,
                )
            }
            if (browser.languages.isNotEmpty()) {
                FilterChipRow(
                    title = "Lingua",
                    choices = browser.languages,
                    selected = controls.languages,
                    onToggle = onToggleLanguage,
                )
            }
            if (browser.conditions.isNotEmpty()) {
                FilterChipRow(
                    title = "Condizione",
                    choices = browser.conditions,
                    selected = controls.conditions,
                    onToggle = onToggleCondition,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Finitura",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = controls.foil == true,
                        onClick = { onToggleFoil(true) },
                        label = { Text("Foil") },
                    )
                    FilterChip(
                        selected = controls.foil == false,
                        onClick = { onToggleFoil(false) },
                        label = { Text("Normale") },
                    )
                }
            }
            SortPicker(sort = controls.sort, onSort = onSort)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                collectionSummary(browser.result.copies, browser.result.total),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (snapshotNote == null) TextButton(
                onClick = onRefreshPrices,
                enabled = !priceRefresh.running,
            ) {
                Text(
                    if (priceRefresh.running && priceRefresh.total > 0) {
                        "Aggiorno ${priceRefresh.done}/${priceRefresh.total}"
                    } else {
                        "Aggiorna prezzi"
                    },
                )
            }
            if (controls.active) {
                TextButton(onClick = onClear) { Text("Rimuovi filtri") }
            }
        }
        snapshotNote?.let { note ->
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        priceRefresh.message?.takeIf { !priceRefresh.running && snapshotNote == null }?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FilterChipRow(
    title: String,
    choices: List<CollectionChoice>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            rowItems(choices, key = { it.value }) { choice ->
                FilterChip(
                    selected = choice.value in selected,
                    onClick = { onToggle(choice.value) },
                    label = { Text(choice.label) },
                )
            }
        }
    }
}

@Composable
private fun SortPicker(
    sort: CollectionSort,
    onSort: (CollectionSort) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Ordine",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box {
            TextButton(onClick = { open = true }) { Text(sortLabel(sort)) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                CollectionSort.entries.forEach { option ->
                    SortMenuItem(
                        label = sortLabel(option),
                        selected = sort == option,
                        onClick = {
                            onSort(option)
                            open = false
                        },
                    )
                }
            }
        }
    }
}

private fun sortLabel(sort: CollectionSort): String = when (sort) {
    CollectionSort.COLLECTOR_NUMBER -> "Numero di collezione"
    CollectionSort.NAME -> "Nome"
    CollectionSort.PRICE_ASC -> "Prezzo crescente"
    CollectionSort.PRICE -> "Prezzo decrescente"
    CollectionSort.DATE_ADDED -> "Data di aggiunta"
}

@Composable
private fun SortMenuItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        leadingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null) }
        } else {
            null
        },
    )
}

@Composable
private fun GameHeader(game: Game, copies: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = (if (open) "▾ " else "▸ ") + game.shareLabel,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (copies == 1) "1 copia" else "$copies copie",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun Set<String>.toggle(key: String): Set<String> = if (key in this) this - key else this + key

@Composable
private fun SectionHeader(section: CollectionSection, open: Boolean = true, onToggle: () -> Unit = {}) {
    val copies = if (section.copies == 1) "1 copia" else "${section.copies} copie"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = (if (open) "▾ " else "▸ ") + section.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = copies,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryTile(
    card: CardEntryEntity,
    selected: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    interested: Boolean = false,
) {
    val price = tilePrice(card)
    val setCode = card.setCode.trim().uppercase()
    val number = card.collectorNumber.trim()
    val badges = collectionTileBadges(card.language, card.foil)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        CardImage(
            url = card.imageUrl,
            contentDescription = card.name,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(63f / 88f),
        )
        if (interested) {
            Icon(
                Icons.Default.Favorite,
                contentDescription = "Mi interessa",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    .padding(3.dp)
                    .size(16.dp),
            )
        }
        if (selected == true) {
            Text(
                text = "✓",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Text(
            text = card.quantity.toString(),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                    ),
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            if (setCode.isNotEmpty()) {
                Text(
                    text = setCode,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            if (number.isNotEmpty() || badges.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (number.isNotEmpty()) {
                        Text(
                            text = number,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    badges.forEach { TileBadge(it) }
                }
            }
            if (price != null) {
                Text(
                    text = price,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TileBadge(text: String) {
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** Language abbreviation, then «Foil» only when the saved row is foil. */
internal fun collectionTileBadges(language: String, foil: Boolean): List<String> {
    val lang = CardLanguage.abbrOf(language)
    return buildList {
        if (lang.isNotEmpty()) add(lang)
        if (foil) add("Foil")
    }
}

@Composable
private fun CardPreviewDialog(
    card: CardEntryEntity,
    onDismiss: () -> Unit,
    onEdit: (() -> Unit)?,
    /** Friend's card: null hides the «Mi interessa» button. */
    interested: Boolean? = null,
    onToggleInterest: () -> Unit = {},
) {
    val number = card.collectorNumber.trim()
    val langAbbr = CardLanguage.abbrOf(card.language)
    val meta = buildList {
        val set = card.setCode.trim().uppercase()
        if (set.isNotEmpty()) add(set)
        if (number.isNotEmpty()) add(number)
        if (langAbbr.isNotEmpty()) add(langAbbr)
    }.joinToString(" · ")
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss,
                ),
        ) {
            CardImage(
                url = card.imageUrl,
                contentDescription = card.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 72.dp)
                    .aspectRatio(63f / 88f)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {},
                    ),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (interested != null) {
                    TextButton(onClick = onToggleInterest) {
                        Icon(
                            if (interested) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = null,
                            tint = Color.White,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (interested) "Ti interessa" else "Mi interessa", color = Color.White)
                    }
                }
                if (onEdit != null) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Modifica", tint = Color.White)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Chiudi", tint = Color.White)
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                        ),
                    )
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Text(
                    text = card.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun tilePrice(card: CardEntryEntity): String? {
    val manual = card.manualPriceEur?.takeIf { it.isNotBlank() }
    if (manual != null) {
        return ListingAverage.display(eur = manual, eurFoil = null, source = "Manuale", foil = false)
    }
    val pricedFoil = card.game.foilChoice && card.foil
    return ListingAverage.display(
        eur = card.priceEur,
        eurFoil = if (card.game.foilChoice) card.priceEurFoil else null,
        source = card.priceSource,
        foil = pricedFoil,
    )
}

@Composable
private fun CardEditSheet(
    card: CardEntryEntity,
    onPreview: () -> Unit,
    onQuantity: (Int) -> Unit,
    onCondition: (CardCondition) -> Unit,
    onLanguage: (CardLanguage) -> Unit,
    onFoil: (Boolean) -> Unit,
    onManualPrice: (String, (Boolean) -> Unit) -> Unit,
    onRefreshPrice: ((String?) -> Unit) -> Unit,
    onRestorePrice: () -> Unit,
    onDelete: () -> Unit,
    quantityShown: Int = card.quantity,
    showPrice: Boolean = true,
) {
    val condition = CardCondition.entries.firstOrNull { it.csvValue == card.condition }
        ?: CardCondition.NEAR_MINT
    val language = CardLanguage.fromCsvValue(card.language) ?: CardLanguage.ENGLISH
    val automatic = CardPrice.automaticRaw(card)
    val automaticRef = CardPrice.automaticReference(card)
    var priceText by remember(card.id, card.manualPriceEur, automatic) {
        mutableStateOf(card.manualPriceEur ?: automatic.orEmpty())
    }
    var priceError by remember(card.id) { mutableStateOf<String?>(null) }
    var refreshingPrice by remember(card.id) { mutableStateOf(false) }
    val pokemon = card.game == Game.POKEMON
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CardImage(
                url = card.imageUrl,
                contentDescription = "Apri a schermo intero",
                modifier = Modifier
                    .size(84.dp, 118.dp)
                    .clickable(onClick = onPreview),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = card.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${card.setCode.uppercase()} · ${card.collectorNumber} · ${language.abbr()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = card.game.shareLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onQuantity(quantityShown - 1) }) {
                Icon(Icons.Default.Remove, contentDescription = "Meno")
            }
            Text(
                text = "Quantità $quantityShown",
                modifier = Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
            IconButton(onClick = { onQuantity(quantityShown + 1) }) {
                Icon(Icons.Default.Add, contentDescription = "Più")
            }
        }
        SimpleDropdown(
            label = "Condizione",
            options = CardCondition.entries.toList(),
            selected = condition,
            onSelect = onCondition,
            labelOf = { it.label },
        )
        SimpleDropdown(
            label = "Lingua",
            options = CardLanguage.entries.toList(),
            selected = language,
            onSelect = onLanguage,
            labelOf = { it.label },
        )
        if (!pokemon) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Foil")
                Switch(checked = card.foil, onCheckedChange = onFoil)
            }
        }
        if (showPrice) {
            OutlinedTextField(
                value = priceText,
                onValueChange = {
                    priceText = it
                    priceError = null
                },
                label = { Text(if (card.game.foilChoice && card.foil) "Prezzo foil (EUR)" else "Prezzo (EUR)") },
                singleLine = true,
                isError = priceError != null,
                supportingText = {
                    val hint = when {
                        priceError != null -> priceError
                        card.manualPriceEur != null ->
                            "Prezzo manuale. L’automatico resta ${automaticRef ?: "n/d"}."
                        automaticRef != null ->
                            "Prezzo automatico: $automaticRef. Un valore qui lo sostituisce anche nell’export."
                        else ->
                            "Nessun prezzo automatico. Un valore qui vale anche per l’export."
                    }
                    Text(hint.orEmpty())
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = {
                        onManualPrice(priceText) { saved ->
                            priceError = if (saved) null else "Inserisci un prezzo maggiore di zero."
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Salva prezzo")
                }
                TextButton(
                    onClick = {
                        if (refreshingPrice) return@TextButton
                        refreshingPrice = true
                        priceError = null
                        onRefreshPrice { error ->
                            refreshingPrice = false
                            priceError = error
                        }
                    },
                    enabled = !refreshingPrice,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (refreshingPrice) "Aggiorno…" else "Aggiorna prezzo")
                }
            }
            if (card.manualPriceEur != null) {
                TextButton(onClick = onRestorePrice, modifier = Modifier.fillMaxWidth()) {
                    Text("Ripristina prezzo automatico")
                }
            }
        }
        TextButton(
            onClick = onDelete,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Delete, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Elimina")
        }
    }
}

private data class MoveConfirm(
    val destinationId: Long?,
    val destinationName: String,
    val quantities: Map<Long, Int>,
)

private data class CopySession(val hostId: Long, val owned: Int)

@Composable
private fun SelectionBar(
    selected: Set<Long>,
    cards: List<CardEntryEntity>,
    visibleIds: Set<Long>,
    onSelectVisible: (Set<Long>) -> Unit,
    onDeselectVisible: (Set<Long>) -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val count = CollectionSelection.count(selected, cards, visibleIds)
    val allVisible = CollectionSelection.allVisibleSelected(selected, visibleIds)
    Column(Modifier.padding(horizontal = 12.dp)) {
        Text(
            CollectionSelection.label(count),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = {
                    if (allVisible) onDeselectVisible(visibleIds) else onSelectVisible(visibleIds)
                },
                enabled = visibleIds.isNotEmpty(),
            ) {
                Text(if (allVisible) "Deseleziona visibili" else "Seleziona visibili")
            }
            TextButton(onClick = onMove, enabled = count.rows > 0) { Text("Sposta") }
            TextButton(onClick = onDelete, enabled = count.rows > 0) { Text("Elimina") }
        }
    }
}

@Composable
private fun MoveDestinationDialog(
    targets: List<CollectionEntity>,
    onDismiss: () -> Unit,
    onPick: (destinationId: Long?, name: String) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sposta in") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (targets.isEmpty()) {
                    Text("Nessun'altra collezione. Creane una nuova.")
                }
                targets.forEach { dest ->
                    TextButton(
                        onClick = { onPick(dest.id, dest.name) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(dest.name) }
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Nuova collezione") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val name = newName.trim()
                if (name.isNotEmpty()) onPick(null, name)
            }) { Text("Nuova collezione") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun MoveQuantityDialog(
    draft: MoveConfirm,
    cards: List<CardEntryEntity>,
    onDismiss: () -> Unit,
    onConfirm: (Map<Long, Int>) -> Unit,
) {
    var quantities by remember(draft) { mutableStateOf(draft.quantities) }
    val chosen = cards.filter { it.id in quantities && it.quantity > 0 }
    val copies = chosen.sumOf { card ->
        (quantities[card.id] ?: card.quantity).coerceIn(1, card.quantity)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conferma spostamento") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Sposta ${chosen.size} carte ($copies copie) in «${draft.destinationName}». " +
                        "Annulla non sposta nulla.",
                )
                chosen.filter { it.quantity > 1 }.forEach { card ->
                    val qty = (quantities[card.id] ?: card.quantity).coerceIn(1, card.quantity)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(card.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = {
                            quantities = quantities + (card.id to (qty - 1).coerceAtLeast(1))
                        }) { Icon(Icons.Default.Remove, contentDescription = "Meno copie") }
                        Text(qty.toString())
                        IconButton(onClick = {
                            quantities = quantities + (card.id to (qty + 1).coerceAtMost(card.quantity))
                        }) { Icon(Icons.Default.Add, contentDescription = "Più copie") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(chosen.associate { it.id to (quantities[it.id] ?: it.quantity).coerceIn(1, it.quantity) }) },
                enabled = chosen.isNotEmpty(),
            ) { Text("Sposta") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}
