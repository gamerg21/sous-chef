package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.CancellationException

internal data class SyncOverview(
    val additions: Int, val edits: Int, val deletions: Int, val awaitingReply: Boolean,
    val cook: ServerCookState = ServerCookState.None
) {
    val total get() = additions + edits + deletions
    val details get() = listOfNotNull(
        "$additions new".takeIf { additions > 0 },
        "$edits edited".takeIf { edits > 0 },
        "$deletions deleted".takeIf { deletions > 0 },
    ).joinToString(" · ")
}

// Read the journal and the same projection used by upload together. A lost
// acknowledgement can still require recovery after a user reverts every edit.
internal fun KitchenStore.syncOverview(rules: Placement): SyncOverview? = readableDatabase.transaction {
    when (source) {
        is ServerKey -> {
            val changes = serverChanges(serverBase(), serverRows())
            val deletes = changes.count { it.sent == null }
            val creates = changes.count { it.sent != null && !it.op.has("remoteId") }
            SyncOverview(creates, changes.size - creates - deletes, deletes, serverPending() != null, serverCookState())
        }
        is HouseholdKey -> {
            val sync = CloudSync(this@syncOverview, rules)
            val changes = sync.pendingOperations()
            SyncOverview(changes.count { it.kind == "create" }, changes.count { it.kind == "update" },
                changes.count { it.kind == "delete" }, sync.awaitingReceipt())
        }
        else -> null
    }
}

@Composable
internal fun SyncChanges(kitchen: Kitchen, state: KitchenState, server: Boolean) {
    val status by kitchen.serverStatus
    val busy = state.busy || state.syncing || server && status.syncing
    key(state.selected, state.offline) {
        var result by remember { mutableStateOf<SyncOverview?>(null) }
        var problem by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(state, busy) {
            if (busy) return@LaunchedEffect
            problem = null
            result = null
            try {
                result = kitchen.syncOverview(state.selected)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                problem = (error as? ServerIssue)?.explanation ?: "Couldn’t check offline changes. Reopen this kitchen to try again."
            }
        }
        if (busy) {
            if (state.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (state.error) {
            Text("Couldn’t verify changes in this kitchen. Check storage and try again.", color = MaterialTheme.colorScheme.error)
        } else {
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            result?.let { SyncChangesText(it, server) }
        }
    }
}

@Composable
internal fun SyncChangesText(result: SyncOverview, server: Boolean) {
    val message = when {
        result.cook == ServerCookState.Unconfirmed -> "Check the cooking result before updating stock again."
        result.cook == ServerCookState.Refreshing -> "The server saved this cook. Refresh to download the updated pantry."
        result.awaitingReply && server -> "The server may have received the last update. Refresh from server to verify it."
        result.awaitingReply -> "iCloud may have received the last update. Sync again to verify it."
        result.total == 0 -> "No pending changes on this device"
        result.total == 1 -> "1 pending change"
        else -> "${result.total} pending changes"
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(message, style = MaterialTheme.typography.titleSmall,
            color = if (result.awaitingReply) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        if (result.total > 0 && !result.awaitingReply) Text(result.details, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun ServerKitchenList(
    kitchen: Kitchen?, state: KitchenState, server: ServerStatus, enabled: Boolean, send: (ServerCommand) -> Unit
) {
    val selected = server.selected
    key(state.selected, server.host, server.email, selected?.id) {
        var retry by remember { mutableIntStateOf(0) }
        var homes by remember { mutableStateOf(server.homes) }
        var issue by remember { mutableStateOf<String?>(null) }
        var loading by remember { mutableStateOf(false) }
        LaunchedEffect(server.homes, retry) {
            homes = server.homes
            if (kitchen == null || selected == null || server.host == null) return@LaunchedEffect
            issue = null
            loading = true
            try {
                homes = kitchen.availableHomes(state.selected, selected)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (error is ServerSessionEnded) homes = emptyList()
                issue = if (error is ServerSessionEnded) "Refresh from server to check your sign-in. Your offline copy is still here."
                    else "Couldn’t check the kitchen list. Your offline copy is still here."
            } finally {
                loading = false
            }
        }
        val alternatives = homes.filter { it.id != selected?.id }
        if (alternatives.isNotEmpty()) {
            SectionTitle("Switch kitchen")
            Text("Each kitchen keeps its own offline copy on this phone.")
        }
        if (issue != null) {
            Text(requireNotNull(issue), style = MaterialTheme.typography.bodyMedium)
            TextButton({ retry++ }, enabled = enabled && !loading) { Text("Retry kitchen list") }
        } else if (!loading && selected != null && homes.isNotEmpty() && homes.none { it.id == selected.id }) {
            Text("This kitchen is no longer on your account. Choose another kitchen or disconnect.")
        }
        for (home in alternatives) {
            OutlinedButton({ send(ServerCommand.Open(home)) }, Modifier.fillMaxWidth(),
                enabled = enabled && !loading && state.session?.keep != true) {
                Text(home.name + " · " + home.role)
            }
        }
    }
}
