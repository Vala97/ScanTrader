package com.scantrader.app.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scantrader.app.ScanTraderApp
import com.scantrader.app.data.db.CollectionWithCount
import com.scantrader.app.data.db.FriendCardRow
import com.scantrader.app.data.db.PersonalCardRow
import com.scantrader.app.data.export.CollectionBackup
import com.scantrader.app.data.export.FriendShare
import com.scantrader.app.data.export.FriendShareIO
import com.scantrader.app.data.prefs.SharerProfile
import com.scantrader.app.ui.search.interestKey
import com.scantrader.app.ui.search.searchFriends
import com.scantrader.app.ui.search.searchPersonal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A share file read and checked, waiting for «Importa». */
data class PendingFriendImport(
    val share: FriendShare,
    /** When the earlier snapshot of the same friend was imported, if any. */
    val replacesImportedAt: Long?,
)

/** The «Amici» tab of Home: share, import, list and delete friends. */
class FriendsViewModel(private val app: ScanTraderApp) : ViewModel() {
    val friends: StateFlow<List<CollectionWithCount>> = app.repository.collections()
        .map { rows -> rows.filter { it.isFriend }.sortedByDescending { it.importedAt ?: it.createdAt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What can be shared: personal collections, never the Cardtrader mirror. */
    val shareable: StateFlow<List<CollectionWithCount>> = app.repository.collections()
        .map { rows ->
            val mirror = app.tracker.mirrorId
            rows.filter { !it.isFriend && it.id != mirror }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val interestCount: StateFlow<Int> = app.friends.interests()
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val sharerName: StateFlow<String> = app.sharer.name
    val pending = MutableStateFlow<PendingFriendImport?>(null)
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            app.incomingShare.filterNotNull().collect { uri ->
                app.incomingShare.value = null
                prepareImport(uri)
            }
        }
    }

    fun clearMessage() {
        message.value = null
    }

    fun dismissPending() {
        pending.value = null
    }

    fun prepareImport(uri: Uri) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            try {
                val share = withContext(Dispatchers.IO) { FriendShareIO.read(app, uri) }
                if (share.sharerId == app.sharer.id) {
                    message.value = FriendShare.OWN_SHARE
                    return@launch
                }
                val earlier = withContext(Dispatchers.IO) { app.friends.existing(share.sharerId) }
                pending.value = PendingFriendImport(share, earlier?.importedAt ?: earlier?.createdAt)
            } catch (t: Throwable) {
                message.value = CollectionBackup.importUserMessage(t)
            } finally {
                busy.value = false
            }
        }
    }

    fun confirmImport() {
        val draft = pending.value ?: return
        if (busy.value) return
        pending.value = null
        viewModelScope.launch {
            busy.value = true
            try {
                val result = withContext(Dispatchers.IO) { app.friends.importShare(draft.share) }
                val copies = if (result.copies == 1) "1 copia" else "${result.copies} copie"
                message.value = if (result.replaced) {
                    "Collezione di ${result.sharerName} aggiornata · $copies"
                } else {
                    "Collezione di ${result.sharerName} importata · $copies"
                }
            } catch (t: Throwable) {
                message.value = CollectionBackup.importUserMessage(t)
            } finally {
                busy.value = false
            }
        }
    }

    /** Saves the name and opens the share sheet with the chosen collections. */
    fun share(context: Context, collectionIds: Set<Long>, name: String) {
        if (busy.value) return
        val clean = SharerProfile.cleanName(name)
        if (clean.isEmpty()) {
            message.value = "Scrivi il tuo nome: è quello che vedrà il tuo amico."
            return
        }
        if (collectionIds.isEmpty()) {
            message.value = "Scegli almeno una collezione da condividere."
            return
        }
        app.sharer.setName(clean)
        viewModelScope.launch {
            busy.value = true
            try {
                val share = withContext(Dispatchers.IO) {
                    app.friends.buildShare(
                        collectionIds = collectionIds,
                        excludeIds = setOfNotNull(app.tracker.mirrorId),
                        sharerId = app.sharer.id,
                        sharerName = clean,
                    )
                }
                if (share.collections.all { it.cards.isEmpty() }) {
                    message.value = "Le collezioni scelte non hanno carte."
                    return@launch
                }
                withContext(Dispatchers.Main) { FriendShareIO.share(context, share) }
            } catch (t: Throwable) {
                message.value = t.message ?: "Condivisione non riuscita."
            } finally {
                busy.value = false
            }
        }
    }

    fun deleteFriend(sharerId: String) {
        viewModelScope.launch { app.friends.deleteFriend(sharerId) }
    }

    companion object {
        fun factory(app: ScanTraderApp) = factoryOf { FriendsViewModel(app) }
    }
}

/** Search across every personal collection, or across every friend. */
@OptIn(FlowPreview::class)
class CrossSearchViewModel(private val app: ScanTraderApp, val friendsMode: Boolean) : ViewModel() {
    val query = MutableStateFlow("")
    val onlyInterests = MutableStateFlow(false)

    private val debounced = query.debounce { if (it.isBlank()) 0L else 250L }

    val interests: StateFlow<Set<String>> = app.friends.interests()
        .map { list -> list.map { interestKey(it.sharerId, it.copyKey) }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val personalResults: StateFlow<List<PersonalCardRow>> =
        combine(app.friends.personalCards(), debounced) { rows, q ->
            if (friendsMode) emptyList() else withContext(Dispatchers.Default) { searchPersonal(rows, q) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val friendResults: StateFlow<List<FriendCardRow>> =
        combine(app.friends.friendCards(), debounced, interests, onlyInterests) { rows, q, marks, only ->
            if (!friendsMode) emptyList() else withContext(Dispatchers.Default) { searchFriends(rows, q, marks, only) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(value: String) {
        query.value = value
    }

    fun setOnlyInterests(value: Boolean) {
        onlyInterests.value = value
    }

    fun toggleInterest(row: FriendCardRow) {
        val key = interestKey(row.ownerId, row.card.copyKey)
        val next = key !in interests.value
        viewModelScope.launch { app.friends.setInterest(row.ownerId, row.card.copyKey, next) }
    }

    companion object {
        fun factory(app: ScanTraderApp, friendsMode: Boolean) =
            factoryOf { CrossSearchViewModel(app, friendsMode) }
    }
}
