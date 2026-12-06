package com.scantrader.app.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scantrader.app.data.db.CollectionWithCount
import com.scantrader.app.ui.FriendsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun friendDate(epochMs: Long): String =
    SimpleDateFormat("dd/MM/yyyy", Locale.ITALY).format(Date(epochMs))

internal fun copiesLabel(n: Int): String = if (n == 1) "1 copia" else "$n copie"

@Composable
fun FriendsTab(
    viewModel: FriendsViewModel,
    onOpenCollection: (Long) -> Unit,
    onSearch: () -> Unit,
) {
    val friends by viewModel.friends.collectAsStateWithLifecycle()
    val shareable by viewModel.shareable.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val savedName by viewModel.sharerName.collectAsStateWithLifecycle()
    val interestCount by viewModel.interestCount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var sharing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CollectionWithCount?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.prepareImport(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Manda le tue collezioni a un amico e guarda le sue. Le collezioni degli amici " +
                        "restano separate dalle tue: si guardano soltanto, non si modificano.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { sharing = true }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Condividi")
                    }
                    OutlinedButton(
                        onClick = { pickFile.launch(arrayOf("application/json", "text/*", "*/*")) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Importa")
                    }
                }
                if (friends.isNotEmpty()) {
                    OutlinedButton(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Chi ha questa carta?")
                    }
                    if (interestCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Favorite,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (interestCount == 1) "1 carta segnata «Mi interessa»"
                                else "$interestCount carte segnate «Mi interessa»",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
        if (friends.isEmpty()) {
            item {
                Column(Modifier.padding(vertical = 24.dp)) {
                    Text("Nessun amico", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Quando un amico ti manda la sua collezione, aprila con ScanTrader o tocca «Importa».",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(friends, key = { it.id }) { friend ->
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenCollection(friend.id) }
                        .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(friend.sharerName ?: friend.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${friend.cardCount} carte · collezione del ${friendDate(friend.createdAt)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { deleting = friend }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Elimina",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }

    if (sharing) {
        ShareCollectionsDialog(
            collections = shareable,
            initialName = savedName,
            onDismiss = { sharing = false },
            onShare = { ids, name ->
                sharing = false
                viewModel.share(context, ids, name)
            },
        )
    }

    pending?.let { draft ->
        val share = draft.share
        AlertDialog(
            onDismissRequest = viewModel::dismissPending,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Collezione di ${share.sharerName.ifBlank { "un amico" }}") },
            text = {
                Text(
                    buildString {
                        append("Condivisa il ${friendDate(share.exportedAt)} · ${copiesLabel(share.copies)}")
                        val names = share.collections.map { it.name }.filter { it.isNotBlank() }
                        if (names.isNotEmpty()) append("\nCollezioni: ${names.joinToString(", ")}")
                        append("\n\nFinisce in Amici, separata dalle tue collezioni.")
                        draft.replacesImportedAt?.let {
                            append(" Sostituisce quella ricevuta il ${friendDate(it)}; le carte «Mi interessa» restano.")
                        }
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmImport, enabled = !busy) {
                    Text(if (draft.replacesImportedAt != null) "Aggiorna" else "Importa")
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissPending) { Text("Annulla") } },
        )
    }

    deleting?.let { friend ->
        val who = friend.sharerName ?: friend.name
        AlertDialog(
            onDismissRequest = { deleting = null },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Elimina") },
            text = {
                Text(
                    "Eliminare la collezione di $who (${friend.cardCount} carte)? " +
                        "Tolte anche le sue carte segnate «Mi interessa». Le tue collezioni non cambiano.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    friend.sharerId?.let(viewModel::deleteFriend)
                    deleting = null
                }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Annulla") } },
        )
    }

    message?.let { text ->
        AlertDialog(
            onDismissRequest = viewModel::clearMessage,
            shape = RoundedCornerShape(28.dp),
            text = { Text(text) },
            confirmButton = { TextButton(onClick = viewModel::clearMessage) { Text("OK") } },
        )
    }
}

@Composable
private fun ShareCollectionsDialog(
    collections: List<CollectionWithCount>,
    initialName: String,
    onDismiss: () -> Unit,
    onShare: (Set<Long>, String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var chosen by remember(collections) { mutableStateOf(collections.map { it.id }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Condividi collezione") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(com.scantrader.app.data.prefs.SharerProfile.MAX_NAME) },
                    label = { Text("Il tuo nome") },
                    supportingText = { Text("Lo vede il tuo amico. Puoi cambiarlo anche in Impostazioni.") },
                    singleLine = true,
                )
                Text("Collezioni da mandare", style = MaterialTheme.typography.labelLarge)
                if (collections.isEmpty()) {
                    Text("Nessuna collezione personale.", style = MaterialTheme.typography.bodyMedium)
                }
                collections.forEach { collection ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                chosen = if (collection.id in chosen) chosen - collection.id else chosen + collection.id
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = collection.id in chosen,
                            onCheckedChange = { on -> chosen = if (on) chosen + collection.id else chosen - collection.id },
                        )
                        Text("${collection.name} · ${collection.cardCount} carte")
                    }
                }
                Text(
                    "Vanno anche i prezzi di mercato salvati con le carte. I prezzi scritti a mano restano tuoi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onShare(chosen, name) },
                enabled = chosen.isNotEmpty() && name.isNotBlank(),
            ) { Text("Condividi") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}
