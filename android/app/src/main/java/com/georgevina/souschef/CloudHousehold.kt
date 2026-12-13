package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val KitchenState.kitchenLabel get() = when {
    offline -> "Offline kitchen"
    selected == "local" -> "On this device"
    selected.startsWith("server-") -> serverName ?: "Server kitchen"
    BuildConfig.DEBUG -> "Test kitchen"
    else -> "iCloud household"
}

internal val KitchenState.householdSummary get() = people?.let { rows ->
    rows.kitchenSummary(shared = rows.any { it.owner && !it.me })
}

@Composable
internal fun HouseholdPeople(state: KitchenState) {
    SectionTitle("People")
    val people = state.people
    if (people == null) {
        Text("Sync to check who’s in this kitchen. Names are available during this session when iCloud shares them.",
            style = MaterialTheme.typography.bodySmall)
        return
    }
    var expanded by remember(people, state.selected) { mutableStateOf(false) }
    val visible = if (expanded) people else people.take(5)
    Card(Modifier.fillMaxWidth()) {
        visible.forEachIndexed { index, person ->
            if (index != 0) HorizontalDivider()
            TrailingDetailRow(Modifier.semantics(mergeDescendants = true) {}.padding(16.dp), leading = {
                Column {
                    Text(person.name, style = MaterialTheme.typography.titleMedium)
                    if (person.invited) Text(listOfNotNull("Waiting to join", person.detail).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                }
            }, trailing = {
                if (person.badge.isNotEmpty()) Text(person.badge, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
            })
        }
        if (people.size > 5) TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
            Text(if (expanded) "Show fewer" else "Show all ${people.size} people")
        }
    }
}

@Composable
private fun OfflineCopies(kitchen: Kitchen, owner: HouseholdKey?, enabled: Boolean) {
    val copies by produceState(emptyList<OfflineKitchen>(), kitchen, owner) {
        value = kitchen.offlineKitchens(owner)
    }
    if (copies.isEmpty()) return
    Text("Offline kitchens", style = MaterialTheme.typography.titleMedium)
    Text(if (owner == null) "Saved on this phone when iCloud sync ended."
        else "Review missing items from this account’s saved copies.", style = MaterialTheme.typography.bodySmall)
    for ((index, copy) in copies.withIndex()) {
        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
            java.text.DateFormat.SHORT).format(java.util.Date(copy.savedAt))
        val action = if (owner == null) "Open" else "Review"
        OutlinedButton({
            if (owner == null) kitchen.openOffline(copy) else kitchen.transferKitchen(offline = copy)
        }, enabled = enabled) { Text("$action copy ${copies.size - index} · $date") }
    }
}

@Composable
internal fun CloudSyncTime(state: KitchenState) {
    val stamp = state.cloudSyncedAt?.let {
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
            java.text.DateFormat.SHORT).format(java.util.Date(it))
    }
    Text(if (stamp == null) "Last iCloud sync unknown on this phone" else "Last iCloud sync · $stamp",
        style = MaterialTheme.typography.bodyMedium)
}

// Only the explicit button opens Chrome. A pull gesture, activity resume or
// restored dialog must never initiate a transfer or present Apple sign-in.
internal val LocalCloudConnection = staticCompositionLocalOf<(android.content.Context, HouseholdKey?) -> HouseholdConnection> {
    { context, key -> CloudTab(context, key).start() }
}

@Composable
internal fun CloudRefreshDialog(kitchen: Kitchen, state: KitchenState, key: HouseholdKey, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss,
        title = { Text("Household sync") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.storageLabel(key, kitchen.serverStatus.value), style = MaterialTheme.typography.titleMedium)
                CloudSyncTime(state)
                SyncChanges(kitchen, state, server = false)
                state.syncStatus?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                if (state.syncing) {
                    Text("Keep Chrome open until the transfer finishes.")
                    OutlinedButton({ kitchen.cancelSync() }) { Text("Cancel sync") }
                } else {
                    Text("Sync opens Chrome to send your changes and check for household updates.")
                    CloudSyncButton(kitchen, key, !state.busy && !state.error && state.placement != null)
                }
            }
        },
        confirmButton = { TextButton(dismiss) { Text("Close") } })
}

@Composable
internal fun CloudSyncButton(kitchen: Kitchen, current: HouseholdKey?, ready: Boolean) {
    val context = LocalContext.current
    val connect = LocalCloudConnection.current
    Button({
        if (current == kitchen.currentHousehold && !kitchen.state.value.busy && !kitchen.state.value.amountPending &&
            !kitchen.state.value.recipePending &&
            BuildConfig.CLOUD_TAB && (current == null || CloudSite.current.accepts(current))) {
            kitchen.exchange(connect(context, current))
        }
    }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
        Text(if (current == null) "Connect with iCloud" else "Sync with iCloud")
    }
}

@Composable
internal fun CloudHousehold(kitchen: Kitchen, state: KitchenState) {
    val context = LocalContext.current
    val current = kitchen.currentHousehold
    val development = CloudSite.current == CloudSite.Development
    val ready = !state.busy && state.placement != null && !state.error
    if (state.offline) {
        InfoPanel("Offline kitchen", "This copy is saved on this phone. Changes here stay separate from iCloud.")
        state.syncStatus?.let { Text(it) }
        if (state.syncing) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Keep Chrome open while Sous Chef checks your kitchen.")
            OutlinedButton({ kitchen.cancelSync() }) { Text("Cancel restore") }
            return
        }
        if (BuildConfig.CLOUD_TAB) {
            Text(if (development) "Restore to test kitchen" else "Restore to iCloud",
                style = MaterialTheme.typography.titleMedium)
            Text("Use the same Apple Account in Chrome. You’ll review missing items before copying anything.")
            Button({
                kitchen.exchange(CloudTab(context, null, restoring = true).start())
            }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("Open existing kitchen") }
            val label = if (development) "Create test kitchen" else "Create iCloud kitchen"
            var asking by rememberSaveable { mutableStateOf(false) }
            OutlinedButton({ asking = true }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text(label) }
            if (asking) AlertDialog(onDismissRequest = { asking = false },
                title = { Text("$label?") },
                text = { Text("Confirm in Chrome to start a new kitchen. Your saved copy stays on this phone. " +
                    "If a kitchen already exists, open it instead.") },
                confirmButton = { TextButton({
                    asking = false
                    kitchen.exchange(CloudTab(context, null, creating = true, restoring = true).start())
                }, enabled = ready) { Text("Continue in Chrome") } },
                dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
        }
        OutlinedButton({ kitchen.useLocal() }, enabled = ready) { Text("Switch to local kitchen") }
        Text("Reopen this copy from Household in your local kitchen.", style = MaterialTheme.typography.bodySmall)
        return
    }
    if (current == null) {
        InfoPanel("Local kitchen", if (BuildConfig.CLOUD_TAB)
            "This kitchen stays on your phone. Connecting opens a separate copy of your iCloud kitchen. You can choose to copy local items after connecting."
            else "Your kitchen is stored on this phone and works offline.")
    } else {
        InfoPanel(if (development) "Development household" else "iCloud household",
            (if (current.shared) "Member" else "Owner") + " · " + state.pending + " pending changes")
        CloudSyncTime(state)
        state.householdSummary?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        if (state.awaitingReceipt) Text("Sync to verify the last update before leaving this kitchen.")
        if (!state.syncing) HouseholdPeople(state)
        if (state.amountPending) {
            if (state.syncStatus != AMOUNT_NOTICE) Text(AMOUNT_NOTICE)
        } else if (state.recipePending) {
            if (state.syncStatus != RECIPE_NOTICE) Text(RECIPE_NOTICE)
        } else Text("You can work offline. Sync to send changes and check for updates from your household.")
    }
    state.syncStatus?.let { Text(it) }
    if (state.syncing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(if (state.managingHousehold) "Review access in Chrome. Return here when you’re done."
            else "Keep the browser open until the transfer finishes.")
        OutlinedButton({ kitchen.cancelSync() }) { Text(if (state.managingHousehold) "Close connection" else "Cancel sync") }
        return
    }
    if (BuildConfig.CLOUD_TAB && (current == null || CloudSite.current.accepts(current))) {
        Text(if (development) "iCloud on this phone · Development" else "Connect through Chrome",
            style = MaterialTheme.typography.titleMedium)
        Text(if (development) "Only the isolated Android test kitchen can open here. The development website must verify this build first."
             else "Sign in with Apple in Chrome to open an existing kitchen or accept a private invitation. Your Apple sign-in stays in the browser.")
        CloudSyncButton(kitchen, current, ready && !state.amountPending && !state.recipePending)
        if (current == null) {
            var asking by rememberSaveable { mutableStateOf(false) }
            val label = if (development) "Create test kitchen" else "Create iCloud kitchen"
            OutlinedButton({ asking = true }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text(label) }
            if (asking) AlertDialog(onDismissRequest = { asking = false },
                title = { Text("$label?") },
                text = { Text("Confirm your account in Chrome to start a kitchen in iCloud. " +
                    "If you already have one, use Connect with iCloud. " +
                    "Your local items stay here until you review, copy and sync them.") },
                confirmButton = { TextButton({
                    asking = false
                    kitchen.exchange(CloudTab(context, null, creating = true).start())
                }, enabled = ready) { Text("Continue in Chrome") } },
                dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
        }
    } else Text("iCloud connection is unavailable in this build.")
    if (current == null) OfflineCopies(kitchen, null, ready)
    if (current != null) {
        if (!current.shared && BuildConfig.CLOUD_TAB && CloudSite.current.accepts(current)) {
            OwnerControls(ready) {
                kitchen.exchange(CloudTab(context, current, managing = true).start(), managing = current)
            }
        }
        val canCopy = ready && state.pending == 0 && !state.awaitingReceipt
        if (!current.shared && current.revision > 0) OfflineCopies(kitchen, current, canCopy)
        OutlinedButton({ kitchen.transferKitchen() }, enabled = canCopy) {
            Text(if (current.shared) "Bring my kitchen along" else "Review local kitchen")
        }
        Text("Review items from this phone’s local kitchen.", style = MaterialTheme.typography.bodySmall)
        if (current.shared && BuildConfig.CLOUD_TAB && CloudSite.current.accepts(current)) {
            OutlinedButton({
                val tab = CloudTab(context, current.personalKey(), preview = true)
                kitchen.exchange(tab.start(), previewing = current)
            }, enabled = canCopy) { Text("Preview my iCloud kitchen") }
            Text("Use the same Apple Account in Chrome to read your personal kitchen. " +
                "You’ll review the copy here before sharing anything.", style = MaterialTheme.typography.bodySmall)
        }
        if (state.pending != 0 || state.awaitingReceipt)
            Text("Sync before copying more items.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton({ kitchen.useLocal() }, enabled = ready) { Text("Switch to local kitchen") }
        Text("Switching keeps pending changes on this phone. Reconnect with the same account and household to sync them.",
            style = MaterialTheme.typography.bodySmall)
        if (!current.shared && BuildConfig.CLOUD_TAB && CloudSite.current.accepts(current)) {
            var asking by rememberSaveable { mutableStateOf(false) }
            val label = if (development) "Remove test kitchen from iCloud" else "Remove kitchen from iCloud"
            TextButton({ asking = true }, enabled = canCopy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(label)
            }
            if (!canCopy && ready) Text("Sync your changes before removing this kitchen.")
            if (asking) AlertDialog(onDismissRequest = { asking = false },
                title = { Text("$label?") },
                text = { Text("This deletes the kitchen from iCloud on all devices. Everyone sharing it loses access. " +
                    "This phone keeps an editable offline copy. You’ll confirm again in Chrome.") },
                confirmButton = { TextButton({
                    asking = false
                    kitchen.exchange(CloudTab(context, current, removing = true).start())
                }, enabled = canCopy) { Text("Continue in Chrome") } },
                dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
        }
        if (BuildConfig.CLOUD_TAB && CloudSite.current.accepts(current) && current.shared) {
            LeaveHousehold(state, ready) {
                kitchen.exchange(CloudTab(context, current, leaving = true).start(), leaving = current)
            }
        }
    }
}

@Composable
internal fun OwnerControls(ready: Boolean, manage: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    OutlinedButton({ asking = true }, enabled = ready) { Text("Manage household") }
    Text("Invite someone, resend a link, remove a member or stop sharing.",
        style = MaterialTheme.typography.bodySmall)
    if (asking) AlertDialog(onDismissRequest = { asking = false },
        title = { Text("Manage your household?") },
        text = { Text("Sign in as the owner in Chrome. You’ll review changes there. " +
            "Invited people can see and edit your whole kitchen. You choose when to send a link.") },
        confirmButton = { TextButton({
            asking = false
            manage()
        }, enabled = ready) { Text("Continue in Chrome") } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
}

@Composable
internal fun LeaveHousehold(state: KitchenState, ready: Boolean, leave: () -> Unit) {
    var asking by rememberSaveable(state.selected) { mutableStateOf(false) }
    val reason = when {
        state.pending != 0 || state.awaitingReceipt -> "Sync and verify all pending changes before leaving."
        state.session?.keep == true -> "Finish cooking before leaving this household."
        state.sharedRecipe != null -> "Review incoming recipes before leaving this household."
        else -> null
    }
    val allowed = ready && reason == null
    TextButton({ asking = true }, enabled = allowed,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
        Text("Leave household")
    }
    reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (asking) AlertDialog(onDismissRequest = { asking = false },
        title = { Text("Leave this household?") },
        text = {
            Text(reason ?: "You’ll lose access to the shared kitchen and its copy will be removed from this phone. " +
                "The owner and other members keep their kitchen. Confirm in Chrome and choose whether to reopen " +
                "your personal iCloud kitchen. Otherwise, the kitchen on this phone will open.")
        },
        confirmButton = { TextButton({
            asking = false
            leave()
        }, enabled = allowed) { Text("Continue in Chrome") } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
}

@Composable
internal fun BringKitchen(review: KitchenTransferReview, state: KitchenState, joining: Boolean,
                          dismiss: () -> Unit, copy: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!state.busy) dismiss() },
        title = { Text(when {
            review.offline != null -> "Restore missing items?"
            review.personal != null -> "Copy personal iCloud items?"
            !review.destination.shared -> "Copy local items to iCloud?"
            joining -> "Bring my kitchen along?"
            else -> "Copy local items?"
        }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val destination = state.householdSummary?.let { "$it (${state.kitchenLabel})" } ?: state.kitchenLabel
                if (review.offline != null) {
                    val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                        java.text.DateFormat.SHORT).format(java.util.Date(review.offline.savedAt))
                    Text("Saved on $date. The offline copy stays on this phone. Records already in $destination keep their edits.")
                    Text("The next sync sends restored items to iCloud. Anyone sharing the kitchen can see and edit them.")
                } else if (review.personal != null) {
                    Text("This snapshot includes only items saved in your personal iCloud kitchen when you opened the preview. " +
                        "Unsynced edits stay separate. The original kitchen won’t change.")
                    Text("Copies go to $destination. All members will see them the next time you sync.")
                } else if (!review.destination.shared) {
                    Text("Your originals stay on this phone. The next sync sends copies to $destination in iCloud. " +
                        "Anyone sharing that kitchen can see and edit them.")
                } else Text("Your local kitchen stays on this phone. Copies go to $destination and are shared with all members the next time you sync.")
                if (review.total > 0) {
                    val pantry = review.items.count { !it.shopping }
                    // Each receipt represents one source row. A matching
                    // grocery may already be counted in the destination list.
                    val shopping = review.total - pantry - review.recipes.size - review.meals.size - review.history.size
                    Text("$pantry pantry items · $shopping groceries\n" +
                        "${review.recipes.size} recipes · ${review.meals.size} planned meals\n" +
                        "${review.history.size} pantry history entries · ${review.photos.size} photos",
                        style = MaterialTheme.typography.titleSmall)
                    Text("Includes notes, labels, favorites and cooking history. Your accounts and active timers stay separate.")
                    if (review.combined > 0) Text("${review.combined} matching open groceries will combine. The larger quantity and existing household notes win.")
                    if (review.unlinked > 0) Text("${review.unlinked} meals have no available recipe.")
                    if (review.remaining > 0) Text("${review.remaining} more items can be reviewed after you sync this batch.")
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide items" else "Review items") }
                    if (expanded) {
                        review.recipes.forEach { Text(it.title) }
                        review.items.forEach { Text("${it.name} · ${it.amount}") }
                        review.meals.forEach { Text("${it.day} · ${it.slot}") }
                        review.history.forEach { Text("${it.on} · ${it.name}") }
                    }
                } else Text(when {
                    review.offline != null -> "There are no missing items to restore."
                    review.personal != null -> "There are no new personal iCloud items to copy."
                    else -> "There are no new local items to copy."
                })
                if (review.skipped > 0) Text(if (review.offline != null)
                    "${review.skipped} existing or previously imported items will be skipped."
                    else "${review.skipped} previously copied items will stay as they are in the household.")
            }
        },
        confirmButton = {
            if (review.total > 0) TextButton(copy, enabled = !state.busy) {
                Text(when {
                    review.offline != null -> if (review.remaining > 0) "Restore this batch" else "Restore items"
                    review.remaining > 0 -> "Copy this batch"
                    !review.destination.shared -> "Copy to iCloud"
                    else -> "Copy to household"
                })
            }
        },
        dismissButton = {
            TextButton(dismiss, enabled = !state.busy) {
                Text(when {
                    review.total == 0 -> "Close"
                    !joining -> "Cancel"
                    !review.destination.shared -> "Keep separate"
                    else -> "Start fresh with theirs"
                })
            }
        })
}
