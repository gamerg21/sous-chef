package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val cook: ServerCookState = ServerCookState.None,
    val purchases: List<CheckoutReview> = emptyList(),
    val amounts: List<AmountReview> = emptyList(),
    val recipes: List<RecipeReview> = emptyList()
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
            SyncOverview(creates, changes.size - creates - deletes, deletes, serverPending() != null, serverCookState(),
                checkoutReviews(), amountReviews(), recipeReviews())
        }
        is HouseholdKey -> {
            val sync = CloudSync(this@syncOverview, rules)
            val changes = sync.pendingOperations()
            SyncOverview(changes.count { it.kind == "create" }, changes.count { it.kind == "update" },
                changes.count { it.kind == "delete" }, sync.awaitingReceipt(), purchases = checkoutReviews(),
                amounts = amountReviews(), recipes = recipeReviews())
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
        var decisionMessage by remember { mutableStateOf<String?>(null) }
        var revision by remember { mutableIntStateOf(0) }
        LaunchedEffect(state, busy, revision) {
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
            decisionMessage?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            result?.let { overview ->
                SyncChangesText(overview, server)
                if (!overview.awaitingReply && overview.cook == ServerCookState.None) {
                    if (overview.purchases.isEmpty() && overview.amounts.isEmpty()) overview.recipes.firstOrNull()?.let { review ->
                        key(review) {
                            RecipeDecision(review, overview.recipes.size) { choice ->
                                kitchen.decideRecipe(review, choice) { saved ->
                                    revision++
                                    decisionMessage = when {
                                        !saved -> "Couldn’t save your choice. Review the latest recipe."
                                        overview.recipes.size > 1 -> "Choice saved. Review the next recipe."
                                        server && status.automatic -> "Recipe saved on this device. Automatic sync will resume."
                                        else -> "Recipe saved on this device. Sync again to update the kitchen."
                                    }
                                }
                            }
                        }
                    }
                    if (overview.purchases.isEmpty()) overview.amounts.firstOrNull()?.let { review ->
                        key(review) {
                            AmountDecision(review, overview.amounts.size) { mine ->
                                kitchen.decideAmount(review, mine) { saved ->
                                    revision++
                                    decisionMessage = when {
                                        !saved -> "Amount changed. Check the latest amounts and try again."
                                        overview.amounts.size > 1 -> "Amount saved. Check the next item."
                                        overview.recipes.isNotEmpty() -> "Amount saved. Review the recipe changes next."
                                        server && status.automatic -> "Amount saved on this device. Automatic sync will resume."
                                        else -> "Amount saved on this device. Sync again to update the kitchen."
                                    }
                                }
                            }
                        }
                    }
                    overview.purchases.firstOrNull()?.let { review ->
                        key(review) {
                            PurchaseDecision(review, overview.purchases.size) { choice ->
                                kitchen.decideCheckout(review, choice) { saved ->
                                    revision++
                                    decisionMessage = when {
                                        !saved -> "Purchase changed. Review the current pantry and try again."
                                        overview.purchases.size > 1 -> "Choice saved. Review the next purchase."
                                        overview.amounts.isNotEmpty() -> "Choice saved. Review the amounts next."
                                        overview.recipes.isNotEmpty() -> "Choice saved. Review the recipe changes next."
                                        server && status.automatic -> "Choice saved on this device. Automatic sync will resume."
                                        choice == CheckoutChoice.KeepRequest -> "Grocery kept. Sync again to update the pantry."
                                        choice == CheckoutChoice.RemoveRequest -> "Removal queued. Sync again to update the household."
                                        choice == CheckoutChoice.KeepExtra -> "Extra batch kept. Sync again to update the pantry."
                                        else -> "Local batch discarded. Sync again to get the latest pantry."
                                    }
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
private fun RecipeDecision(review: RecipeReview, count: Int, confirm: (RecipeChoice) -> Unit) {
    var choice by remember { mutableStateOf<RecipeChoice?>(null) }
    val title = review.mine.title
    val sections = review.parts.joinToString(" and ") { it.name.lowercase() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (count == 1) "Review recipe changes" else "Review recipe changes ($count)",
                style = MaterialTheme.typography.titleMedium)
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(if (review.attempted != null)
                "iCloud didn’t confirm your last upload. Compare it with both current versions, then choose which to keep."
            else "Two devices changed the $sections. Choose a version for the sections below. Other edits stay in place.")
            val household = review.theirs
            for (part in review.parts) {
                Text(part.name, style = MaterialTheme.typography.titleMedium)
                val versions = buildList {
                    if (part in review.submitted && review.attempted != null) add("Last upload" to review.attempted)
                    add("This device" to review.mine)
                    add("Household" to household)
                }
                for ((label, recipe) in versions) {
                    Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    val lines = when (part) {
                        RecipePart.Steps -> recipe.steps.mapIndexed { index, step -> "${index + 1}. ${step.text}" }
                        RecipePart.Ingredients -> recipe.ingredients.map { row ->
                            row.line() + if (row.mappingLabel.isBlank()) "" else " · Pantry match · ${row.mappingLabel}"
                        }
                    }
                    Text(lines.joinToString("\n").ifEmpty { "No ${part.name.lowercase()}" })
                }
            }
            Button({ choice = RecipeChoice.Both }, Modifier.fillMaxWidth()) { Text("Keep both recipes") }
            OutlinedButton({ choice = RecipeChoice.Household }, Modifier.fillMaxWidth()) { Text("Use household changes") }
            OutlinedButton({ choice = RecipeChoice.Device }, Modifier.fillMaxWidth()) { Text("Use my changes") }
        }
    }
    choice?.let { selected ->
        AlertDialog(onDismissRequest = { choice = null },
            title = { Text(when (selected) {
                RecipeChoice.Both -> "Keep both recipes?"
                RecipeChoice.Household -> "Use household changes?"
                RecipeChoice.Device -> "Use your changes?"
            }) },
            text = {
                Text(when (selected) {
                    RecipeChoice.Both -> "Keep the household $sections in $title and save your version as $title (copy). " +
                        "The meal plan and timers stay with the original. The next sync shares the copy with your household."
                    RecipeChoice.Household -> "Replace the $sections on this device with the household version of $title."
                    RecipeChoice.Device -> "The next sync will replace the household $sections in $title with your version."
                }, Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = { TextButton({ choice = null; confirm(selected) }) { Text("Confirm choice") } },
            dismissButton = { TextButton({ choice = null }) { Text("Cancel") } })
    }
}

@Composable
private fun AmountDecision(review: AmountReview, count: Int, confirm: (Boolean) -> Unit) {
    val row = review.mine
    val theirs = review.theirs
    var choice by remember { mutableStateOf<Boolean?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (count == 1) "Review amount" else "Review amounts ($count)", style = MaterialTheme.typography.titleMedium)
            Text(if (row.shopping) "Shopping · ${row.name}" else "${row.place.name} · ${row.name}",
                style = MaterialTheme.typography.titleSmall)
            if (review.attempted != null) {
                Text("The last upload wasn’t confirmed. Check the amount you have before choosing. Other edits stay in place.")
                Text("Last upload · ${review.attempted}")
            } else Text("Two devices edited this amount. Choose one amount to keep. Other edits stay in place.")
            Text("This device · ${row.reviewAmount()}")
            Text("Household · ${theirs.reviewAmount()}")
            Button({ choice = false }, Modifier.fillMaxWidth()) { Text("Use household amount") }
            OutlinedButton({ choice = true }, Modifier.fillMaxWidth()) { Text("Use my amount") }
        }
    }
    choice?.let { mine ->
        AlertDialog(onDismissRequest = { choice = null },
            title = { Text(if (mine) "Use your amount?" else "Use household amount?") },
            text = {
                Text(if (mine) "The next sync will send ${row.reviewAmount()} for ${row.name} to the household."
                    else "Replace this device’s amount for ${row.name} with ${theirs.reviewAmount()}.",
                    Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton({ choice = null; confirm(mine) }) { Text("Confirm amount") }
            },
            dismissButton = { TextButton({ choice = null }) { Text("Cancel") } })
    }
}

@Composable
private fun PurchaseDecision(review: CheckoutReview, count: Int, confirm: (CheckoutChoice) -> Unit) {
    val request = review.request
    if (request != null) {
        EditedPurchase(review.lot, CloudRecords.toFood(request), count, confirm)
        return
    }
    val lot = review.lot
    var separate by remember { mutableStateOf<Boolean?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (count == 1) "Review purchase" else "Review purchases ($count)",
                style = MaterialTheme.typography.titleMedium)
            Text("Another device removed ${review.name} from Shopping. It may already be in the pantry. " +
                "Sync is paused until you decide what to do with this phone’s stock.")
            Text(listOfNotNull(lot.name, lot.amount, lot.place.name, lot.expires?.expiryLabel()).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall)
            if (lot.note.isNotBlank()) Text(lot.note)
            Button({ separate = false }, Modifier.fillMaxWidth()) { Text("Use household stock") }
            OutlinedButton({ separate = true }, Modifier.fillMaxWidth()) { Text("Keep as another purchase") }
        }
    }
    separate?.let { keep ->
        AlertDialog(onDismissRequest = { separate = null },
            title = { Text(if (keep) "Keep another purchase?" else "Use household stock?") },
            text = {
                Text((if (keep) "The household will get an extra ${lot.amount} of ${lot.name} as a separate batch."
                    else "Discard this phone’s ${lot.amount} of ${lot.name} and any unsynced edits to this batch. " +
                        "If the other cook only cleared the list, this purchase won’t be added.") +
                    " Sync again to get the latest pantry.", Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton({
                    separate = null
                    confirm(if (keep) CheckoutChoice.KeepExtra else CheckoutChoice.UseHousehold)
                }) { Text(if (keep) "Keep extra batch" else "Discard local batch") }
            },
            dismissButton = { TextButton({ separate = null }) { Text("Cancel") } })
    }
}

@Composable
private fun EditedPurchase(lot: Food, request: Food, count: Int, confirm: (CheckoutChoice) -> Unit) {
    var choice by remember { mutableStateOf<CheckoutChoice?>(null) }
    val amount = when {
        !request.unspecified -> request.amount
        request.unit.isBlank() -> "No amount"
        else -> "No quantity (${request.unit})"
    }
    val description = "${request.name} · $amount"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (count == 1) "Review purchase" else "Review purchases ($count)",
                style = MaterialTheme.typography.titleMedium)
            Text("Someone changed this grocery while you were putting it away. Did your purchase cover the updated request?")
            Text("In your pantry", style = MaterialTheme.typography.titleSmall)
            Text("${lot.name} · ${lot.amount} · ${lot.place.name}")
            if (lot.note.isNotBlank()) Text(lot.note)
            Text("Household shopping list", style = MaterialTheme.typography.titleSmall)
            Text(description)
            Text(listOf(if (request.checked) "In the cart" else "Still needed", request.category)
                .filter { it.isNotBlank() }.joinToString(" · "))
            if (request.note.isNotBlank()) Text(request.note)
            Text("Either choice keeps your pantry stock.")
            Button({ choice = CheckoutChoice.KeepRequest }, Modifier.fillMaxWidth()) { Text("Keep on shopping list") }
            OutlinedButton({ choice = CheckoutChoice.RemoveRequest }, Modifier.fillMaxWidth()) { Text("Remove as purchased") }
        }
    }
    choice?.let { selected ->
        val keep = selected == CheckoutChoice.KeepRequest
        AlertDialog(onDismissRequest = { choice = null },
            title = { Text(if (keep) "Keep this grocery?" else "Remove this grocery?") },
            text = {
                Text(if (keep) "Keep $description on the household shopping list and restore it on this phone."
                    else "The next sync will remove $description from Shopping for everyone. Your pantry amount stays at ${lot.amount}.",
                    Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton({ choice = null; confirm(selected) }) { Text(if (keep) "Keep grocery" else "Confirm removal") }
            },
            dismissButton = { TextButton({ choice = null }) { Text("Cancel") } })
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
