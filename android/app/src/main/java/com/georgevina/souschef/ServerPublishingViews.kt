package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
internal fun ServerShareForm(
    route: ServerCommunity, recipe: Recipe, state: KitchenState, config: CommunityConfig, publishing: ServerPublishing,
    syncing: Boolean, syncMessage: String?, sync: () -> Unit, read: (String) -> ByteArray?,
    current: () -> Boolean, direct: () -> Unit, close: () -> Unit
) {
    if (state.selected != route.key.database || state.recipes.none { it.id == recipe.id }) return
    val source = ShareSource(state.selected, recipe.id)
    val recipeId = state.serverRecipes.entries.singleOrNull { it.value == recipe.id }?.key
    val share by publishing.state.collectAsState()
    var operation by rememberSaveable(source) { mutableStateOf("") }
    val outcome = share.takeIf { it.operation == operation && it.key == route.key }
    val busy = share.busy || syncing || state.busy
    var accepted by remember(route.origin) { mutableStateOf(config.accepted(route.origin)) }
    var retry by remember { mutableIntStateOf(0) }
    var profile by remember(route) { mutableStateOf<PublicCook?>(null) }
    var review by remember(route, recipe, recipeId) { mutableStateOf<ServerPublication?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var confirm by remember(review) { mutableStateOf(false) }
    var confirmSync by remember { mutableStateOf(false) }
    var requestedSync by remember { mutableStateOf(false) }
    var consent by remember(route.origin) { mutableStateOf(false) }
    val owner = profile?.let { Publisher(route.origin, it.id) }
    var agreed by remember(owner) { mutableStateOf(owner != null && config.publications.agreed(owner)) }
    LaunchedEffect(route, recipe, recipeId, retry, accepted, busy) {
        if (!accepted || busy || outcome?.result != null) return@LaunchedEffect
        loading = true
        error = null
        review = null
        try {
            val account = route.account()
            profile = account.profile
            val cook = account.profile
            when {
                !account.configured -> error = "Community isn’t configured on this kitchen server."
                account.legacy -> error = "Update your kitchen server to review sharing options."
                cook == null -> error = "Connect a Community account on your kitchen server’s website, then refresh."
                else -> {
                    if (consent) {
                        config.publications.agree(Publisher(route.origin, cook.id))
                        consent = false
                    }
                    if (recipeId != null) review = route.publication(recipeId, recipe, cook.id)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: ServerIssue) {
            error = if (e.explanation.startsWith("Update your")) "Update the kitchen server to review sharing options."
                else e.explanation
        } catch (_: Exception) {
            error = "Couldn’t review this recipe. Check your connection and server version."
        } finally { loading = false }
    }
    val checked = review
    val done = outcome?.result
    ShareDialog("Share with the community", busy, close, secure = true) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SharePreview(recipe)
            if (done != null) {
                ShareCompletion(done, close)
                return@Column
            }
            Text("${route.home.name} · ${route.host}", style = MaterialTheme.typography.bodySmall)
            if (requestedSync) syncMessage?.let { Text(it) }
            val failure = error
            when {
                !accepted -> Guidelines(server = true) {
                    config.accept(route.origin)
                    consent = true
                    accepted = true
                }
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                failure != null -> {
                    Text(failure, color = MaterialTheme.colorScheme.error)
                    OutlinedButton({ retry++ }, enabled = !busy) { Text("Refresh") }
                }
                owner != null && !agreed -> {
                    Text("Publishing as ${profile?.name}")
                    Guidelines(server = true) { config.publications.agree(owner); agreed = true }
                }
                owner != null -> {
                    if (recipeId == null || checked?.matches == false) {
                        Text("Sync your recipe to ${route.home.name} before publishing.")
                        OutlinedButton({ confirmSync = true }, enabled = !busy) { Text("Sync kitchen") }
                    }
                    if (checked != null && checked.owner == owner) {
                        Text("Publishing as ${profile?.name}", fontWeight = FontWeight.SemiBold)
                        Text(checked.service, style = MaterialTheme.typography.bodySmall)
                        if (checked.matches) {
                            key(checked.review) {
                                var visibility by rememberSaveable { mutableStateOf(checked.visibility ?: ShareVisibility.Public) }
                                var photo by rememberSaveable { mutableStateOf(false) }
                                var url by rememberSaveable { mutableStateOf(false) }
                                PublicationOptions(recipe, visibility, { visibility = it }, photo, { photo = it }, url, { url = it }, busy)
                                if (checked.visibility != null && (recipe.photo != null || recipe.publicSourceUrl() != null))
                                    Text("An update replaces the previous photo and source link. Select the ones you want to keep.")
                                Button({
                                    operation = newId()
                                    publishing.publish(route, operation, checked,
                                        ShareDraft(source, recipe, visibility, photo, url, false), read, current)
                                }, Modifier.fillMaxWidth(), enabled = !busy && !state.error) {
                                    Text(if (checked.visibility == null) "Publish recipe" else "Update recipe")
                                }
                            }
                        }
                        if (checked.remoteId != null && checked.visibility != null) {
                            TextButton({ confirm = true }, enabled = !busy) { Text("Unpublish", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            outcome?.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            TextButton(direct, enabled = !busy) { Text("Use direct Community instead") }
        }
    }
    if (confirm && checked?.remoteId != null) ConfirmUnpublish(recipe.title, { confirm = false }) {
        confirm = false
        operation = newId()
        publishing.remove(route, operation, checked.owner, checked.remoteId)
    }
    if (confirmSync) AlertDialog(onDismissRequest = { confirmSync = false },
        title = { Text("Sync this kitchen?") },
        text = { Text("All pending edits will go to ${route.home.name} on your server. You’ll review sharing separately.") },
        confirmButton = {
            Button({ confirmSync = false; requestedSync = true; sync() }, enabled = !busy) { Text("Sync now") }
        }, dismissButton = { TextButton({ confirmSync = false }) { Text("Cancel") } })
}

@Composable
internal fun ServerOwnerActions(route: ServerCommunity, state: KitchenState, kitchen: Kitchen, listing: Publication) {
    val owner = Publisher(route.origin, listing.author.id)
    val sharing = kitchen.serverPublishing
    val status by sharing.state.collectAsState()
    var operation by rememberSaveable(listing.id) { mutableStateOf("") }
    var editing by rememberSaveable(listing.id) { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val source by produceState<String?>(null, route, listing.id, owner) {
        try { value = route.source(owner.cook, listing.id) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Can still remove the publication by ID. */ }
    }
    source?.let(state.serverRecipes::get)?.let { id ->
        state.recipes.find { it.id == id }?.let { recipe ->
            TextButton({ editing = true }, enabled = !status.busy) { Text("Edit sharing") }
            if (editing) ShareRecipeSheet(recipe, kitchen) { editing = false }
        }
    }
    TextButton({ confirm = true }, enabled = !status.busy) { Text("Unpublish") }
    if (status.operation == operation && status.owner == owner)
        status.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (confirm) ConfirmUnpublish(listing.title, { confirm = false }) {
        confirm = false
        operation = newId()
        sharing.remove(route, operation, owner, listing.id)
    }
}
