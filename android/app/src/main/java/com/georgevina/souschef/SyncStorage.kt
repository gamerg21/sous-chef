package com.georgevina.souschef

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

internal fun KitchenState.householdOptions() = householdSummary ?: when {
    offline -> "Manage this offline copy"
    selected.startsWith("server-") -> "Connected to a companion server"
    selected != "local" -> "Sync and manage access"
    BuildConfig.CLOUD_TAB -> "iCloud and saved kitchens"
    else -> "Local and saved kitchens"
}

internal fun KitchenState.storageLabel(household: HouseholdKey?, server: ServerStatus) = when {
    offline -> "Offline kitchen · This device"
    selected.startsWith("server-") -> listOfNotNull(
        server.host?.removePrefix("https://")?.trimEnd('/') ?: "Companion server", serverName
    ).joinToString(" · ")
    household != null -> (if (BuildConfig.DEBUG) "Test iCloud" else "iCloud") +
        when {
            household.shared || people?.any { !it.me } == true -> " · Shared"
            people != null -> " · Personal"
            else -> " · Owner"
        }
    else -> "This device"
}

private fun KitchenState.readyForFiles(server: ServerStatus) =
    !busy && !error && placement != null && !server.syncing

@Composable
internal fun SyncStorage(kitchen: Kitchen, state: KitchenState, scroll: ScrollState = rememberScrollState(),
                         open: (String) -> Unit) {
    val household = kitchen.currentHousehold
    val server by kitchen.serverStatus
    val companion = state.selected.startsWith("server-")
    val label = state.storageLabel(household, server)
    val destination = state.householdSummary?.let { "$it ($label)" } ?: label
    val ready = state.readyForFiles(server)
    val review by kitchen.backupReview
    val status by kitchen.backupStatus
    val context = LocalContext.current
    val resolver = context.contentResolver
    var pickerScope by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable(state.backupScope) { mutableStateOf<String?>(null) }

    fun picked(uri: Uri?, use: (String, Uri) -> Unit) {
        val scope = pickerScope
        pickerScope = null
        if (uri == null) return
        // Files can return before Compose collects the end of preparation,
        // or after another kitchen operation starts. Use the live writer.
        val current = kitchen.state.value
        when {
            scope != current.backupScope -> error = "Kitchen changed. Choose the file again."
            uri.scheme != "content" -> error = "Choose a document using Android Files."
            !current.readyForFiles(kitchen.serverStatus.value) || kitchen.backupReview.value != null ->
                error = "Wait for the kitchen to finish updating and try again."
            else -> use(scope, uri)
        }
    }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmShare by rememberSaveable(state.backupScope, state.recipes) { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = exportId
        exportId = null
        picked(uri) { scope, file ->
            kitchen.exportBackup(scope, id) { requireNotNull(resolver.openOutputStream(file, "wt")) }
        }
        kitchen.cancelExport(id)
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        picked(uri) { scope, file -> kitchen.previewBackup(scope) { requireNotNull(resolver.openInputStream(file)) } }
    }
    fun launchPicker(action: () -> Unit) {
        pickerScope = state.backupScope
        error = null
        kitchen.backupStatus.value = null
        try {
            action()
        } catch (_: SecurityException) {
            pickerScope = null
            error = "Android denied access to the file picker."
        } catch (_: ActivityNotFoundException) {
            pickerScope = null
            error = "Android couldn’t open a file picker."
        }
    }
    fun prepare(share: Boolean) {
        val scope = state.backupScope
        error = null
        coroutine.launch {
            val export = kitchen.prepareExport(scope, state.recipes) ?: return@launch
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                kitchen.cancelExport(export.id)
                error = "Return to Sync and Storage and export again."
                return@launch
            }
            if (share) {
                val selected = kitchen.takeExport(scope, export.id) ?: return@launch
                try {
                    context.startActivity(selected.chooser(context))
                    kitchen.backupStatus.value = scope to ("Prepared ${recipeCount(selected.count)} for sharing." + selected.warning)
                } catch (_: Exception) {
                    selected.close()
                    error = "Couldn’t open the share sheet. Try Export recipes instead."
                }
            } else {
                exportId = export.id
                launchPicker { save.launch(export.name) }
                if (pickerScope == null) {
                    kitchen.cancelExport(export.id)
                    exportId = null
                }
            }
        }
    }
    if (confirmShare) AlertDialog(
        onDismissRequest = { confirmShare = false },
        title = { Text("Share recipe backup?") },
        text = { Text("This file includes ${recipeCount(state.recipes.size)} from $destination, including notes and available photos. Choose a trusted recipient.") },
        confirmButton = {
            TextButton({ confirmShare = false; prepare(true) }, enabled = ready && state.recipes.isNotEmpty()) {
                Text("Choose app")
            }
        },
        dismissButton = { TextButton({ confirmShare = false }) { Text("Cancel") } })
    LaunchedEffect(state.backupScope, review) {
        review?.let { if (it.scope != state.backupScope) kitchen.discardBackup() }
    }
    Column(Modifier.verticalScroll(scroll).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Current kitchen")
        InfoPanel(destination, when {
            state.offline -> "This copy stays on this phone. Open Household to review your saved kitchens."
            companion -> when {
                server.syncing -> "Syncing with your server…"
                state.checkoutPending -> "Uploads are paused until you review the purchases below."
                state.amountPending -> "Uploads are paused until you review the amounts below."
                state.recipePending -> "Uploads are paused until you review the recipe changes below."
                server.needsAttention -> "Check server sync before continuing."
                server.loaded && server.host == null -> "Working from the offline copy on this phone."
                state.session?.showing == false -> "Automatic sync waits while cooking is paused."
                server.automatic -> "Automatic sync is on while Sous Chef is open."
                else -> "Changes stay on this phone until you sync."
            }
            household != null -> when {
                state.syncing -> "Syncing with iCloud…"
                household.shared -> "Member · This kitchen is stored on this phone and in the owner’s iCloud. Your personal kitchen stays separate."
                else -> "Owner · This kitchen is stored on this phone and in your iCloud. People you invite can see shared changes."
            }
            else -> "Your kitchen stays on this phone and works offline."
        })
        if (companion) {
            ServerSettings(state, server, kitchen, embedded = true, send = kitchen::server)
        } else if (!state.offline) {
            if (household != null) {
                CloudSyncTime(state)
                SyncChanges(kitchen, state, server = false)
            }
            state.syncStatus?.takeUnless {
                state.amountPending && it == AMOUNT_NOTICE || state.recipePending && it == RECIPE_NOTICE
            }?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            when {
                state.syncing -> OutlinedButton({ kitchen.cancelSync() }) { Text("Cancel sync") }
                !BuildConfig.CLOUD_TAB || household != null && !CloudSite.current.accepts(household) ->
                    Text("iCloud connection is unavailable in this build.", style = MaterialTheme.typography.bodyMedium)
                else -> {
                    Text(if (CloudSite.current == CloudSite.Development)
                        "Development only. Chrome opens the isolated test kitchen."
                    else "Sign in with Apple in Chrome to sync. Keep the browser open until the transfer finishes.",
                        style = MaterialTheme.typography.bodyMedium)
                    CloudSyncButton(kitchen, household, ready && !state.amountPending && !state.recipePending && pickerScope == null && review == null)
                }
            }
        }
        if (!companion) SettingLink(SettingPage.Household, state.householdOptions(), open)
        if (household == null && !state.offline) SettingLink(SettingPage.Server,
            if (companion) "Account settings and local import" else "Connect a self-hosted kitchen", open)
        SectionTitle("Recipe backup")
        Text("${recipeCount(state.recipes.size)} in this kitchen. A JSON backup includes notes and available photos. " +
            "Keep the file somewhere private.", style = MaterialTheme.typography.bodyMedium)
        if (state.recipes.size > 500) Text("Export includes every recipe. Split large backups into groups of 500 before importing.")
        val enabled = ready && pickerScope == null && review == null
        Button({ prepare(false) },
            enabled = enabled && state.recipes.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Export recipes") }
        OutlinedButton({ confirmShare = true }, enabled = enabled && state.recipes.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()) { Text("Share backup") }
        OutlinedButton({ launchPicker { load.launch(arrayOf("application/json", "text/json", "text/plain", "application/octet-stream")) } },
            enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Import recipes") }
        Text("Choose a Sous Chef backup from Android, iOS or the web. Review up to 500 recipes before adding them.",
            style = MaterialTheme.typography.bodySmall)
        (error ?: status?.takeIf { it.first == state.backupScope }?.second)?.let { message ->
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
    review?.takeIf { it.scope == state.backupScope }?.let { pending ->
        AlertDialog(onDismissRequest = kitchen::discardBackup,
            title = { Text(if (pending.count > 0) "Add ${recipeCount(pending.count)}?" else "No recipes to import") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (pending.count > 0) {
                        Text("Destination · $destination")
                        Text(pending.titles.joinToString("\n") + if (pending.count > 3) "\n…" else "")
                        Text("Each recipe becomes a new copy. Matching titles can create duplicates.")
                        if (companion || household != null) Text("Other members can see these recipes after sync." +
                            if (companion && server.automatic) " Automatic sync is on." else "")
                    }
                    if (pending.skipped > 0) Text("Skipped ${pending.skipped} without titles or beyond the first 500.")
                    if (pending.trimmed > 0) Text("Skipped ${pending.trimmed} lines beyond 200 ingredients or steps per recipe.")
                    if (pending.missingPhotos > 0) Text("Photos unavailable · ${pending.missingPhotos}")
                }
            },
            confirmButton = {
                if (pending.count > 0) TextButton({ kitchen.importBackup(pending) }, enabled = ready) { Text("Add recipes") }
                else TextButton(kitchen::discardBackup) { Text("OK") }
            },
            dismissButton = { if (pending.count > 0) TextButton(kitchen::discardBackup) { Text("Cancel") } })
    }
}
