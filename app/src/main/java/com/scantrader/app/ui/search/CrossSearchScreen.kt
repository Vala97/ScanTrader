package com.scantrader.app.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scantrader.app.data.catalog.ListingAverage
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.ui.CrossSearchViewModel
import com.scantrader.app.ui.components.CardImage
import com.scantrader.app.ui.theme.scanTraderAppBarColors

/** One line under the card name: set, number, language, condition, foil. */
internal fun crossSearchDetail(card: CardEntryEntity): String = buildList {
    val set = card.setCode.trim().uppercase()
    if (set.isNotEmpty()) add(set)
    card.collectorNumber.trim().takeIf { it.isNotEmpty() }?.let { add("#$it") }
    CardLanguage.abbrOf(card.language).takeIf { it.isNotEmpty() }?.let { add(it) }
    val condition = CardCondition.entries.firstOrNull { it.csvValue == card.condition }?.label ?: card.condition.trim()
    if (condition.isNotEmpty()) add(condition)
    if (card.foil) add("Foil")
}.joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrossSearchScreen(
    viewModel: CrossSearchViewModel,
    onBack: () -> Unit,
    onOpenCard: (collectionId: Long, cardId: Long) -> Unit,
) {
    val friends = viewModel.friendsMode
    val query by viewModel.query.collectAsStateWithLifecycle()
    val onlyInterests by viewModel.onlyInterests.collectAsStateWithLifecycle()
    val personal by viewModel.personalResults.collectAsStateWithLifecycle()
    val friendRows by viewModel.friendResults.collectAsStateWithLifecycle()
    val interests by viewModel.interests.collectAsStateWithLifecycle()
    val count = if (friends) friendRows.size else personal.size
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (friends) "Chi ha questa carta?" else "Cerca in tutte le collezioni",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                colors = scanTraderAppBarColors(),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                singleLine = true,
                label = { Text("Nome, espansione o numero") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (query.isEmpty()) null else {
                    {
                        IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancella ricerca")
                        }
                    }
                },
            )
            if (friends) {
                FilterChip(
                    selected = onlyInterests,
                    onClick = { viewModel.setOnlyInterests(!onlyInterests) },
                    label = { Text("Solo «Mi interessa»") },
                    leadingIcon = { Icon(Icons.Default.Favorite, contentDescription = null) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
            val hint = when {
                query.isBlank() && !(friends && onlyInterests) ->
                    if (friends) "Cerca una carta tra le collezioni dei tuoi amici. Esempio: «Lightning Bolt 161»."
                    else "Cerca una carta in tutte le tue collezioni. Esempio: «Lightning Bolt 161» o «LEA»."
                count == 0 -> "Nessuna carta trovata."
                count >= CROSS_SEARCH_LIMIT -> "Primi $CROSS_SEARCH_LIMIT risultati: scrivi qualcosa in più."
                else -> if (count == 1) "1 risultato" else "$count risultati"
            }
            Text(
                hint,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (friends) {
                    items(friendRows, key = { "${it.ownerId}:${it.card.id}" }) { row ->
                        val card = row.card
                        val marked = interestKey(row.ownerId, card.copyKey) in interests
                        val price = ListingAverage.display(
                            eur = card.priceEur,
                            eurFoil = if (card.game.foilChoice) card.priceEurFoil else null,
                            source = null,
                            foil = card.game.foilChoice && card.foil,
                        )
                        ResultRow(
                            card = card,
                            owner = "${row.ownerName} · ×${card.quantity}" + (price?.let { " · $it" } ?: ""),
                            onClick = { onOpenCard(card.collectionId, card.id) },
                            trailing = {
                                IconButton(onClick = { viewModel.toggleInterest(row) }) {
                                    Icon(
                                        if (marked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                        contentDescription = if (marked) "Togli «Mi interessa»" else "Mi interessa",
                                        tint = if (marked) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                        )
                    }
                } else {
                    items(personal, key = { it.card.id }) { row ->
                        ResultRow(
                            card = row.card,
                            owner = "${row.collectionName} · ×${row.card.quantity}",
                            onClick = { onOpenCard(row.card.collectionId, row.card.id) },
                            trailing = {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    card: CardEntryEntity,
    owner: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CardImage(
            url = card.imageUrl,
            contentDescription = card.name,
            modifier = Modifier
                .width(48.dp)
                .height(67.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                card.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                crossSearchDetail(card),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                owner,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
    HorizontalDivider()
}
