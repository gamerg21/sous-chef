package com.georgevina.souschef

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ShareDialog(title: String, busy: Boolean, close: () -> Unit,
                         secure: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = { if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false,
        securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) {
        Surface(Modifier.widthIn(max = 580.dp).fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    TextButton(close, enabled = !busy) { Text("Close") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                content()
            }
        }
    }
}

@Composable
internal fun ConfirmUnpublish(title: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Unpublish this recipe?") },
        text = { Text("$title will disappear from Community and its link will stop working. Copies people already saved stay with them.") },
        confirmButton = {
            TextButton(confirm) { Text("Unpublish", color = MaterialTheme.colorScheme.error) }
        }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable
internal fun Guidelines(guest: Boolean = false, server: Boolean = false, agree: () -> Unit) {
    SectionTitle("Community guidelines")
    Text("Share recipes you have the right to publish. Anyone who can open your recipe can save a copy.")
    Text("No hateful, harassing, sexual, violent or illegal content. No spam, scams or misleading food safety advice.")
    Text("Report a recipe or tip from the recipe page. Moderators can remove recipes and ban cooks who break the rules.")
    CommunityResource("Read the full guidelines", COMMUNITY_GUIDELINES)
    if (server) Text("By continuing, you agree to the guidelines. Searches and saves go through your kitchen server. Saved copies are shared with this kitchen.")
    else Text("By continuing, you agree to the guidelines. Saved recipes are checked for updates using their Community IDs. Saves count once per installation.")
    Button(agree, Modifier.fillMaxWidth()) { Text(if (guest) "Browse without an account" else "Agree and continue") }
}

@Composable
private fun ShareOption(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox, change),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(12.dp))
        Text(label, Modifier.weight(1f))
    }
}

@Composable
internal fun SharePreview(recipe: Recipe) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RecipeImage(recipe, Modifier.size(68.dp).clip(MaterialTheme.shapes.large), 200)
        Column {
            Text(recipe.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            Text("${recipe.ingredients.size} ingredients · ${recipe.steps.size} steps")
        }
    }
}

@Composable
internal fun ShareCompletion(outcome: ShareEvent, close: () -> Unit) {
    if (outcome.visibility == null) {
        SectionTitle("Removed from the community")
        Text("Your kitchen recipe and copies people already saved are unchanged.")
    } else {
        SectionTitle("Published to the community")
        Text(if (outcome.visibility == ShareVisibility.Public) "Anyone can find this recipe in Community."
            else "Anyone with the link can open this recipe. It won’t appear in the public feed.")
    }
    Button(close, Modifier.fillMaxWidth()) { Text("Done") }
}

@Composable
internal fun PublicationOptions(recipe: Recipe, visibility: ShareVisibility, setVisibility: (ShareVisibility) -> Unit,
                                photo: Boolean, setPhoto: (Boolean) -> Unit, url: Boolean, setUrl: (Boolean) -> Unit,
                                busy: Boolean) {
    SectionTitle("Who can see it")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ShareVisibility.entries.forEachIndexed { index, choice ->
            SegmentedButton(visibility == choice, { setVisibility(choice) },
                SegmentedButtonDefaults.itemShape(index, ShareVisibility.entries.size), enabled = !busy) {
                Text(choice.label)
            }
        }
    }
    Text(if (visibility == ShareVisibility.Public) "Anyone can find this recipe in Community."
        else "Only people with the link can open it. It won’t appear in Community.")
    Text("Shares the title, summary, tags, portions, time, ingredients including their notes, and steps. Private notes and pantry links stay in your kitchen.")
    if (recipe.photo != null) ShareOption("Include photo", photo, !busy, setPhoto)
    recipe.publicSourceUrl()?.let {
        ShareOption("Include source link\n$it", url, !busy, setUrl)
    }
    if (recipe.communityAuthor.isNotBlank()) Text("Originally shared by ${recipe.communityAuthor}. Only publish with permission.")
}

@Composable
internal fun ShareRecipeSheet(recipe: Recipe, kitchen: Kitchen, directOnly: Boolean = false, close: () -> Unit) {
    val state by kitchen.state.collectAsStateWithLifecycle()
    val selected = state.selected
    DisposableEffect(kitchen) {
        kitchen.publicationOpen.value = true
        onDispose { kitchen.publicationOpen.value = false }
    }
    var direct by rememberSaveable(selected, recipe.id) { mutableStateOf(directOnly) }
    if (!direct && selected.startsWith("server-")) {
        val server = rememberServerCommunity(kitchen, selected)
        if (server == null) ShareDialog("Share with the community", false, close) {
            Text("Reconnect your kitchen server in Settings to manage shared recipes.")
            TextButton({ direct = true }) { Text("Use direct Community instead") }
        } else {
            val status by kitchen.serverStatus
            val photos = LocalPhotos.current
            ServerShareForm(server, recipe, state, kitchen.communityConfig, kitchen.serverPublishing,
                status.syncing, status.message, { kitchen.server(ServerCommand.Sync) },
                { photos?.read(it) }, {
                    val current = kitchen.state.value
                    !current.busy && !current.error && current.selected == selected &&
                        current.recipes.any { it == recipe } && !kitchen.serverStatus.value.syncing
                }, { direct = true }, close)
        }
        return
    }
    val production = kitchen.currentHousehold?.environment == "production"
    val account = kitchen.community
    val photos = LocalPhotos.current
    ShareRecipeForm(account, recipe, selected, production, { photos?.read(it) }, {
        val current = kitchen.state.value
        !current.busy && current.selected == selected && current.recipes.any { it == recipe }
    }, close)
}

@Composable
internal fun ShareRecipeForm(account: CommunityAccount, recipe: Recipe, selected: String, production: Boolean,
                            readPhoto: (String) -> ByteArray?, current: () -> Boolean, close: () -> Unit) {
    val status by account.state.collectAsStateWithLifecycle()
    val event by account.share.collectAsStateWithLifecycle()
    val owner = status.publisher
    val source = remember(selected, recipe.id) { ShareSource(selected, recipe.id) }
    val previous = remember(owner, source, event) { owner?.let { account.links.lookup(it, source) } }
    var operation by rememberSaveable(owner, source) { mutableStateOf("") }
    val outcome = event?.takeIf { it.operation == operation }
    var agreed by remember(owner) { mutableStateOf(owner != null && account.links.agreed(owner)) }
    var visibility by rememberSaveable(owner, source) { mutableStateOf(previous?.visibility ?: ShareVisibility.Public) }
    var photo by rememberSaveable(owner, source, recipe.photo) { mutableStateOf(recipe.photo != null && previous?.includePhoto != false) }
    var url by rememberSaveable(owner, source, recipe.sourceURL) { mutableStateOf(recipe.publicSourceUrl() != null && previous?.includeUrl != false) }
    var confirm by remember { mutableStateOf(false) }
    ShareDialog("Share with the community", status.busy, close) {
        if (selected.startsWith("server-")) Text("Publishing uses your phone’s direct Community account at ${status.origin}.")
        key(owner, outcome, agreed) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SharePreview(recipe)
                if (outcome != null) {
                    ShareCompletion(outcome, close)
                } else if (owner == null) {
                    Text("Sign in to publish. You can browse and save recipes without an account.")
                    AccountButton(account)
                } else if (!agreed) {
                    Guidelines { account.acceptGuidelines(owner); agreed = true }
                } else {
                    Text("Published as ${status.profile?.name}", fontWeight = FontWeight.SemiBold)
                    Text(owner.origin, style = MaterialTheme.typography.bodySmall)
                    PublicationOptions(recipe, visibility, { visibility = it }, photo, { photo = it }, url, { url = it }, status.busy)
                    if (previous != null) TextButton({ confirm = true }, enabled = !status.busy) {
                        Text("Unpublish", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if (owner != null && agreed && outcome == null) {
            if (operation.isNotBlank()) status.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({
                operation = newId()
                account.publish(owner, operation, ShareDraft(source, recipe, visibility, photo, url, production),
                    readPhoto, current)
            }, Modifier.fillMaxWidth(), enabled = !status.busy) {
                Text(if (previous == null) "Publish recipe" else "Update recipe")
            }
        }
        if (confirm && owner != null && previous != null) ConfirmUnpublish(recipe.title, { confirm = false }) {
            confirm = false
            operation = newId()
            account.unpublish(owner, operation, previous.id)
        }
    }
}

private data class SharedList(
    val rows: List<OwnedRecipe> = emptyList(), val more: String? = null,
    val loading: Boolean = true, val error: String? = null,
)

@Composable
internal fun MySharedRecipes(account: CommunityAccount, owner: Publisher, close: () -> Unit) {
    val state by account.state.collectAsStateWithLifecycle()
    val event by account.share.collectAsStateWithLifecycle()
    if (state.publisher != owner) return
    SharedRecipesList(owner, state.busy, state.message, event,
        { account.myRecipes(owner, it) }, { operation, id -> account.unpublish(owner, operation, id) }, close)
}

@Composable
internal fun SharedRecipesList(owner: Publisher, busy: Boolean, message: String?, event: ShareEvent?,
                               load: suspend (String?) -> OwnedPage, remove: (String, String) -> Unit, close: () -> Unit) {
    var cursor by remember { mutableStateOf<String?>(null) }
    var list by remember(owner) { mutableStateOf(SharedList()) }
    var retry by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<OwnedRecipe?>(null) }
    var operation by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(owner, cursor, retry) {
        list = list.copy(loading = true, error = null)
        try {
            val page = load(cursor)
            val combined = if (cursor == null) page.rows else list.rows + page.rows
            list = SharedList(combined.distinctBy { it.listing.id }, page.cursor, loading = false)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            list = list.copy(loading = false, error = "Couldn’t load shared recipes. Check your connection.")
        }
    }
    LaunchedEffect(event) {
        val result = event
        if (result?.operation == operation && result.visibility == null) {
            list = list.copy(rows = list.rows.filterNot { it.listing.id == result.id })
        }
    }
    // The lazy item count, cards and footer must describe one response,
    // even when the request finishes during the dialog's first measure.
    val (rows, more, loading, error) = list
    ShareDialog("My shared recipes", busy, close, secure = true) {
        if (operation.isNotBlank()) message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)) {
            items(rows, key = { it.listing.id }) { item ->
                OwnedCard(item, owner.origin, !busy && !loading) { removing = item }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (error != null) item {
                Text(error)
                TextButton({ retry++ }) { Text("Try again") }
            } else {
                if (rows.isEmpty() && more == null) item {
                    InfoPanel("Nothing shared yet", "Open a recipe and choose Publish to community.")
                }
                item {
                    if (more != null) OutlinedButton({ cursor = more }) { Text("Load more") }
                    TextButton({ cursor = null; retry++ }) { Text("Refresh shared recipes") }
                }
            }
        }
        removing?.let { row ->
            ConfirmUnpublish(row.listing.title, { removing = null }) {
                removing = null
                operation = newId()
                remove(operation, row.listing.id)
            }
        }
    }
}

@Composable
private fun OwnedCard(item: OwnedRecipe, origin: String, enabled: Boolean, remove: () -> Unit) {
    val row = item.listing
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.visible && row.photo.isNotEmpty()) {
                    val photo by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, row.photo) {
                        try {
                            value = withContext(Dispatchers.IO) { PhotoCodec.decode(RecipeWeb.photo(row.photo), 240).asImageBitmap() }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { value = null }
                    }
                    photo?.let { Image(it, null, Modifier.size(64.dp).clip(MaterialTheme.shapes.medium),
                        contentScale = ContentScale.Crop) }
                }
                Column {
                    Text(row.title, fontWeight = FontWeight.Bold)
                    Text(item.status, color = MaterialTheme.colorScheme.primary)
                }
            }
            when {
                item.removed -> Text("A moderator removed this recipe for breaking the guidelines.")
                item.review -> Text("Hidden while moderators review a report.")
                item.visibility == "unlisted" -> Text("Only people with the link can open this recipe.")
            }
            if (item.visible) {
                Text("${row.likes} likes · ${row.saves} saves · ${row.made} made")
                CommunityShareLink(row, origin)
            }
            if (item.canRemove) TextButton(remove, enabled = enabled) {
                Text("Unpublish", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun CommunityShareLink(row: Publication, origin: String) {
    val link = row.shareUrl ?: CommunityLink.url(row.id)?.takeIf { origin == COMMUNITY } ?: return
    val context = LocalContext.current
    TextButton({
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, row.title).putExtra(Intent.EXTRA_TEXT, link)
        context.startActivity(Intent.createChooser(send, row.title))
    }) { Text("Share link") }
}

@Composable
private fun OwnerActions(account: CommunityAccount, owner: Publisher, row: Publication, local: Recipe?, kitchen: Kitchen) {
    val state by account.state.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(false) }
    if (local != null) {
        TextButton({ editing = true }, enabled = !state.busy) { Text("Edit sharing") }
        if (editing) ShareRecipeSheet(local, kitchen, directOnly = true) { editing = false }
    }
    TextButton({ confirm = true }, enabled = !state.busy) { Text("Unpublish") }
    if (requested) state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (confirm) ConfirmUnpublish(row.title, { confirm = false }) {
        confirm = false
        requested = true
        account.unpublish(owner, newId(), row.id)
    }
}

@Composable
internal fun OwnRecipeActions(state: KitchenState, kitchen: Kitchen, data: PublishedRecipe) {
    val account = kitchen.community
    val status by account.state.collectAsStateWithLifecycle()
    val owner = status.publisher ?: return
    if (owner.cook != data.listing.author.id || owner.origin != data.origin) return
    val local by produceState<Recipe?>(null, state.selected, state.recipes, data.listing.id, owner) {
        value = withContext(Dispatchers.IO) {
            state.recipes.firstOrNull { account.links.lookup(owner, ShareSource(state.selected, it.id))?.id == data.listing.id }
        }
    }
    OwnerActions(account, owner, data.listing, local, kitchen)
}
