package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun CommunityUpdatesBanner(updates: CommunityUpdates, state: KitchenState, config: CommunityConfig) {
    val status by updates.changes.collectAsStateWithLifecycle()
    val rows = remember(status, state.copies, state.recipes, state.selected, config.origin) { status.pending(state, config) }
    var show by rememberSaveable(state.selected, config.origin) { mutableStateOf(false) }
    val working = state.busy || status.checking || status.working != null
    if (rows.isNotEmpty()) {
        Surface({ show = true }, Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.primaryContainer) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Refresh, null)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(if (rows.size == 1) "A saved recipe has an update" else "${rows.size} saved recipes have updates",
                        fontWeight = FontWeight.SemiBold)
                    Text("Review changes from their cooks", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    } else if (state.copies.values.any { it.origin == config.origin }) {
        TextButton({ show = true }) { Text("Recipe updates") }
    }
    if (show) ShareDialog("Recipe updates", status.working != null, { show = false }) {
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 10.dp)) {
            item {
                if (status.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                status.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!status.checking && status.message == null && rows.isEmpty()) {
                    InfoPanel("Everything is up to date", "New versions of your saved recipes will appear here.")
                }
                TextButton({ updates.check(force = true) }, enabled = !working) { Text("Check for updates") }
            }
            items(rows, key = { it.copy.recipe }) {
                UpdateCard(updates, it, working, inRecipe = false)
            }
        }
    }
}

@Composable
internal fun SavedCopyNotice(updates: CommunityUpdates, state: KitchenState, config: CommunityConfig, recipe: String) {
    val status by updates.changes.collectAsStateWithLifecycle()
    val pending = remember(status, state.copies, state.recipes, state.selected, config.origin) {
        status.pending(state, config).firstOrNull { it.recipe.id == recipe }
    } ?: return
    UpdateCard(updates, pending, state.busy || status.working != null || status.checking, inRecipe = true)
    status.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateCard(updates: CommunityUpdates, update: CopyUpdate, busy: Boolean, inRecipe: Boolean) {
    var confirm by remember(update) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (inRecipe) "The community recipe was updated" else update.recipe.title,
                fontWeight = FontWeight.Bold)
            Text("The cook changed this recipe since you saved it.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ confirm = true }, enabled = !busy) { Text("Update") }
                OutlinedButton({ updates.resolve(update, replace = false) }, enabled = !busy) { Text("Not now") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Update ${update.recipe.title}?") },
        text = {
            Text("The cook’s latest title, description, photo, tags, servings, time, ingredients and steps will replace yours. Edits to those fields will be lost. Your notes, nutrition, favorites and cooking history stay.",
                Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            Button({ confirm = false; updates.resolve(update, replace = true) }, enabled = !busy) { Text("Replace my copy") }
        }, dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
}
