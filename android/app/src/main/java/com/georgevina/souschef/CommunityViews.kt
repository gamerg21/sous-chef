package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun CommunityPreferences(account: CommunityAccount, config: CommunityConfig, server: ServerCommunity?,
                                  page: String, open: (String) -> Unit) {
    val status by account.state.collectAsStateWithLifecycle()
    val origin = status.origin
    var address by rememberSaveable(origin) { mutableStateOf(origin.takeUnless { it == COMMUNITY }.orEmpty()) }
    val scroll = rememberScrollState()
    if (page == "Server filters") {
        if (server == null) Text("Reconnect the server to manage filters.")
        else key(server.origin) { CommunityFilters(config, server.origin, server) }
        return
    }
    if (page == "Blocked and hidden") {
        key(origin) { CommunityFilters(config, origin) }
        return
    }
    val valid = communityOrigin(address)
    Column(Modifier.imePadding().verticalScroll(scroll).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (server != null) {
            SectionTitle("Server Community · ${server.home.name}")
            Text("Manage your profile from Community. Link accounts on your kitchen server’s website.")
            OutlinedButton({ open("Server filters") }) { Text("Server filters") }
            SectionTitle("Direct Community")
        }
        AccountButton(account)
        Text("Browse and save public recipes without an account. Searches go to the selected service. Direct browsing matches pantry items on this device. Server browsing uses your kitchen server.")
        SectionTitle("Safety")
        val blocked = remember(origin) { config.hidden(true, origin).size }
        val hidden = remember(origin) { config.hidden(false, origin).size }
        Surface(onClick = { open("Blocked and hidden") }, shape = MaterialTheme.shapes.large) {
            TrailingDetailRow(Modifier.padding(16.dp), leading = {
                Column {
                    Text("Blocked cooks and hidden recipes", fontWeight = FontWeight.SemiBold)
                    if (blocked == 0) Text("No blocked cooks", style = MaterialTheme.typography.bodyMedium)
                    if (hidden == 0) Text("No hidden recipes", style = MaterialTheme.typography.bodyMedium)
                }
            }, trailing = {
                if (blocked + hidden > 0) Badge { Text((blocked + hidden).toString()) }
            })
        }
        Text("Report a recipe or tip from its menu. Blocking a cook hides their recipes and tips on this device.")
        CommunityResource("Community guidelines", COMMUNITY_GUIDELINES)
        CommunityResource("Contact Sous Chef", "mailto:$REPORT_EMAIL")
        SectionTitle("Community address")
        if (status.profile != null) Text("Sign out before switching communities.")
        OutlinedTextField(address, { if (it.length <= 512) address = it }, Modifier.fillMaxWidth(),
            label = { Text("Custom community address") }, placeholder = { Text("https://…") },
            isError = valid == null, singleLine = true)
        Text(if (valid == null) "Enter a public HTTPS address." else "Leave empty for Sous Chef Community.")
        Button({ account.select(origin, address) }, enabled = valid != null && valid != origin && !status.busy && status.profile == null) {
            Text("Save address")
        }
    }
}

@Composable
internal fun CommunityFilters(config: CommunityConfig, origin: String, server: ServerCommunity? = null) {
    val change = rememberAction()
    var refresh by remember { mutableIntStateOf(0) }
    var legacy by remember(server) { mutableStateOf(false) }
    LaunchedEffect(server) {
        if (server != null && config.accepted(origin)) change.run {
            try { config.serverFilters(origin, server.hidden()) }
            catch (e: ServerIssue) {
                if (!e.unknownOperation) throw e
                legacy = true
            }
            refresh++
        }
    }
    val blocked = remember(refresh) { config.hidden(true, origin).toList().sortedBy { it.second.lowercase() } }
    val hidden = remember(refresh) { config.hidden(false, origin).toList().sortedBy { it.second.lowercase() } }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        change.error?.let { message ->
            item { Text(message, color = MaterialTheme.colorScheme.error) }
        }
        for (cooks in listOf(true, false)) {
            val rows = if (cooks) blocked else hidden
            item { SectionTitle(if (cooks) "Blocked cooks" else "Hidden recipes") }
            if (rows.isEmpty()) item { Text(if (cooks) "No blocked cooks" else "No hidden recipes") }
            items(rows, key = { "$cooks-${it.first}" }) { (id, name) ->
                val action = if (cooks) "Unblock" else "Unhide"
                TrailingDetailRow(leading = { Text(name) }, trailing = {
                    TextButton({
                        if (server != null) change.run {
                            if (!legacy) server.hide(cooks, id, name, false)
                            config.serverFilter(origin, cooks, id, null)
                            refresh++
                        } else if (config.origin == origin) {
                            config.hide(cooks, id, null, origin)
                            refresh++
                        }
                    }, Modifier.semantics { contentDescription = "$action $name" }, enabled = !change.busy) { Text(action) }
                })
            }
            item {
                Text(if (cooks) "Recipes and tips from blocked cooks are hidden."
                    else if (server != null && !legacy) "Changes apply to your kitchen server account. Unhiding doesn’t withdraw a report."
                    else "Hiding applies to this community on this device. Unhiding a recipe doesn’t withdraw a report.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun CommunityScreen(state: KitchenState, kitchen: Kitchen, open: (String) -> Unit) {
    val companion = state.selected.startsWith("server-")
    var direct by rememberSaveable(state.selected) { mutableStateOf(false) }
    val link = kitchen.linkedRecipe.value?.takeIf { it.kitchen == state.selected }
    // A branded URL belongs to Sous Chef Community. A server can point
    // to a different service, even when its feed looks identical.
    if (link != null && kitchen.communityConfig.origin != COMMUNITY) {
        Column {
            InfoPanel("Different Community", "This link belongs to Sous Chef Community. Clear the custom Community address in Settings before opening it.")
            TextButton({ kitchen.linkedRecipe.value = null }) { Text("Dismiss") }
        }
        return
    }
    if (companion && !direct && link == null) {
        val route = rememberServerCommunity(kitchen, state.selected)
        if (route != null) key(state.selected) {
            ServerCommunityScreen(state, kitchen, route, { direct = true }, open)
        } else Column {
            Text("Reconnect your kitchen server in Settings. Your saved recipes are available offline.")
            TextButton({ direct = true }) { Text("Use direct Community instead") }
        }
        return
    }
    val context = LocalContext.current
    val config = kitchen.communityConfig
    val account = kitchen.community
    val status by account.state.collectAsStateWithLifecycle()
    val origin = status.origin
    Column {
        if (companion) {
            LaunchedEffect(link) { if (link != null) direct = true }
            TextButton({ kitchen.linkedRecipe.value = null; direct = false }) { Text("Return to server Community") }
        }
        var accepted by remember(origin) { mutableStateOf(config.accepted(origin)) }
        if (!accepted) {
            AccountButton(account)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Guidelines(guest = status.profile == null) {
                    config.accept(origin)
                    status.publisher?.let { account.links.agree(it) }
                    accepted = true
                }
            }
            return@Column
        }
        val viewer = status.profile?.id
        val client = remember(origin, viewer) {
            val social = viewer?.let { id -> CommunitySocial(id) { path, body -> account.post(origin, id, path, body) } }
            CommunityClient(origin, context.cacheDir, social, CommunityHttp) { account.read(origin, it) }
        }
        val legacy by client.compatibility.collectAsStateWithLifecycle()
        if (legacy) Text("This Community supports search and saving recipes.")
        else {
            AccountButton(account)
            LaunchedEffect(origin, state.selected) { kitchen.updates.check() }
        }
        val share by account.share.collectAsStateWithLifecycle()
        key(origin, state.selected) { CommunityBrowser(state, kitchen, client, config, share, open) }
    }
}

// Keep the original feed alive while viewing a cook, including local
// pantry results, pagination and the last successfully loaded cursor.
private class BrowserFeed {
    val rows = mutableStateOf<List<Publication>>(emptyList())
    val cursor = mutableStateOf<String?>(null)
    val more = mutableStateOf<String?>(null)
    val busy = mutableStateOf(true)
    val failed = mutableStateOf(false)
    val stalled = mutableStateOf(false)
    val pages = mutableSetOf<String>()
    val retry = mutableIntStateOf(0)
    var request: Pair<String?, Int>? = null

    fun update(row: Publication) {
        rows.value = rows.value.map {
            if (it.id != row.id) it else it.copy(made = row.made, rating = row.rating, saved = row.saved)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommunityBrowser(state: KitchenState, kitchen: Kitchen, client: CommunityClient,
                              config: CommunityConfig, share: ShareEvent? = null, open: (String) -> Unit) {
    val legacy by client.compatibility.collectAsStateWithLifecycle()
    var routes by rememberSaveable(stateSaver = CommunityRoutes.saver) { mutableStateOf(CommunityRoutes()) }
    val link = kitchen.linkedRecipe.value
    LaunchedEffect(link, client, state.selected) {
        if (link == null || link.kitchen != state.selected || client.origin != COMMUNITY || client.server != null ||
            kitchen.linkedRecipe.value != link) return@LaunchedEffect
        val id = link.publication ?: return@LaunchedEffect
        if (routes.recipe != id) routes = routes.openRecipe(id)
        kitchen.linkedRecipe.value = null
    }
    val selected = routes.recipe
    val author = routes.cook
    val actions = key(client, state.selected, legacy) {
        val scope = rememberCoroutineScope()
        remember(scope) { CommunityReactions(client.social.takeUnless { legacy }, scope) }
    }
    key(client.origin, actions.viewer) { ReactionMessages(actions, kitchen, client.server) }
    var sort by rememberSaveable(client.social?.viewer) { mutableStateOf("new") }
    var search by rememberSaveable { mutableStateOf("") }
    var draft by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf("") }
    var filters by remember { mutableIntStateOf(0) }
    var tags by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    val filterScope = rememberCoroutineScope()
    var localOnly by remember { mutableStateOf(false) }
    val blocked = remember(filters) { config.hidden(true, client.origin) }
    val hidden = remember(filters) { config.hidden(false, client.origin) }
    val focus = LocalFocusManager.current
    fun reset() { search = ""; draft = ""; tag = "" }
    fun submit() {
        focus.clearFocus()
        search = draft.trim()
    }
    LaunchedEffect(draft) {
        if (draft.isNotEmpty()) delay(450)
        search = draft.trim()
    }
    val social = client.social.takeUnless { legacy }
    val following = !legacy && sort == "following" && search.isEmpty() && author.isEmpty()
    val needsSignIn = following && social == null
    val pantry = !legacy && sort == "pantry" && search.isEmpty() && author.isEmpty()
    val rootQuery = when {
        search.isNotEmpty() -> Feed(search = search)
        !legacy && sort == "following" -> Feed("following")
        else -> Feed(if (legacy) "new" else sort, tag = if (legacy) "" else tag)
    }
    val query = if (author.isEmpty()) rootQuery else Feed(author = author)
    val root = remember(client, rootQuery) { BrowserFeed() }
    val feed = if (author.isEmpty()) root else remember(client, author) { BrowserFeed() }
    var retry by feed.retry
    var rows by feed.rows
    var cursor by feed.cursor
    var more by feed.more
    var busy by feed.busy
    var failed by feed.failed
    var profile by remember(client, author) { mutableStateOf<PublicCook?>(null) }
    var profileError by remember(client, author) { mutableStateOf<String?>(null) }
    val blockedName = blocked[author]
    fun update(row: Publication) {
        root.update(row)
        if (root !== feed) feed.update(row)
    }
    val rootList = key(actions.viewer, rootQuery) { rememberLazyGridState() }
    val list = if (author.isEmpty()) rootList else key(actions.viewer, author) { rememberLazyGridState() }
    val sortScroll = rememberScrollState()
    val tagScroll = rememberScrollState()

    var observed by remember { mutableStateOf(share?.operation) }
    LaunchedEffect(share) {
        if (share != null && share.operation != observed) {
            observed = share.operation
            if (share.visibility == null) routes = routes.removeRecipe(share.id)
            if (share.visibility != ShareVisibility.Public) {
                rows = rows.filterNot { it.id == share.id }
                root.rows.value = root.rows.value.filterNot { it.id == share.id }
            }
            root.cursor.value = null
            if (root !== feed) root.retry.intValue++
            cursor = null
            retry++
        }
    }
    LaunchedEffect(client, root.retry.intValue, legacy) {
        if (legacy) return@LaunchedEffect
        try { tags = withContext(Dispatchers.IO) { client.tags() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Tags are optional. */ }
    }
    LaunchedEffect(client, author, retry, legacy, blockedName) {
        if (!legacy && author.isNotEmpty() && blockedName == null) {
            profileError = null
            val version = actions.readVersion
            try {
                val loaded = withContext(Dispatchers.IO) { client.cook(author) }
                actions.reconcile(loaded, version)
                profile = loaded
            } catch (e: CancellationException) { throw e }
            catch (_: MissingJsonEndpoint) { profileError = "Cook not found" }
            catch (_: Exception) { profileError = "Couldn’t load this cook" }
        }
    }
    var stalled by feed.stalled
    val loaded = feed.pages
    LaunchedEffect(client, feed, cursor, retry, needsSignIn, blockedName) {
        if (needsSignIn || blockedName != null) {
            busy = false
            return@LaunchedEffect
        }
        if (!busy && feed.request == (cursor to retry)) return@LaunchedEffect
        if (cursor == null) loaded.clear()
        val position = cursor
        val request = position to retry
        val version = actions.readVersion
        busy = true
        failed = false
        try {
            val seen = if (position == null) emptySet() else rows.mapTo(mutableSetOf()) { it.id }
            val page = withContext(Dispatchers.IO) {
                client.visiblePage(query, position, seen, blocked.keys, hidden.keys)
            }
            if (request != (cursor to retry)) return@LaunchedEffect
            actions.reconcile(page.rows, version, following)
            feed.request = request
            rows = (if (position == null) page.rows else rows + page.rows).distinctBy { it.id }
            position?.let(loaded::add)
            stalled = page.rows.isEmpty()
            more = page.cursor?.takeUnless { it in loaded }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }
    BackHandler(routes.active || search.isNotEmpty() || tag.isNotEmpty()) {
        if (routes.active) routes = routes.back() else reset()
    }
    var changingBlock by remember(client) { mutableStateOf(false) }
    fun hide(cooks: Boolean, id: String, label: String, reported: Boolean) {
        config.hide(cooks, id, label, client.origin)
        client.server?.takeUnless { client.legacy }?.let { server ->
            if (reported) config.serverFilter(server.origin, cooks, id, label)
            else filterScope.launch {
                if (cooks) changingBlock = true
                try {
                    server.hide(cooks, id, label, true)
                    config.serverFilter(server.origin, cooks, id, label)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { localOnly = true }
                finally { if (cooks) changingBlock = false }
            }
        }
        filters++
        if (cooks) {
            // Drop recipe routes that could reveal a newly blocked author.
            routes = if (author == id) CommunityRoutes().openCook(id) else CommunityRoutes()
        } else routes = routes.removeRecipe(id)
    }
    val candidates = rows.filterNot {
        it.author.id in blocked || it.id in hidden || following && actions.unfollowed(it.author.id) ||
            author.isNotEmpty() && it.author.id != author
    }
    val visible = if (legacy || pantry && client.server == null) key(client, query, legacy) {
        val ranked by produceState(emptyList<Publication>(), candidates, state.items) {
            value = withContext(Dispatchers.Default) {
                if (legacy) CommunityPantry.withMatches(candidates, state.items)
                else CommunityPantry.rank(candidates, state.items)
            }
        }
        ranked.filterNot { it.author.id in blocked || it.id in hidden }
    } else candidates
    if (selected in hidden) {
        TextButton({ routes = routes.back() }) { Text("Back to recipes") }
        InfoPanel("Recipe hidden", "You can unhide this recipe in Community settings.")
        return
    }
    if (selected.isNotEmpty()) {
        key(client, selected) {
            CommunityDetail(selected, state, kitchen, client, blocked, open,
                publicationChange = share?.takeIf { it.id == selected && it.visibility != null }?.operation,
                actions = actions, updated = ::update, back = { routes = routes.back() },
                byCook = { routes = routes.openCook(it) },
                hide = ::hide)
        }
        return
    }

    var reporting by remember(client) { mutableStateOf<Publication?>(null) }
    var blocking by remember(client) { mutableStateOf<PublicCook?>(null) }
    reporting?.let { row ->
        val target = ReportTarget(client.origin, row, legacy = legacy)
        ReportDialog(target, { handled ->
            reporting = null
            if (handled) hide(false, row.id, row.title, true)
        }, emailOnly = legacy) { reason, note ->
            client.sendReport(kitchen, target, reason, note)
        }
    }
    blocking?.let { cook ->
        ConfirmBlock(cook, { blocking = null }) {
            blocking = null
            hide(true, cook.id, cook.name, false)
        }
    }
    if (localOnly) Text("Hidden on this device. Couldn’t confirm the change on the server.")
    if (author.isNotEmpty()) {
        TextButton({ routes = routes.back() }) { Text(if (routes.back().recipe.isEmpty()) "Back to recipes" else "Back to recipe") }
        if (blockedName != null) {
            val unblock = rememberAction()
            Column(Modifier.verticalScroll(rememberScrollState())) {
                InfoPanel("You blocked $blockedName", "Their recipes and tips are hidden for you.")
                Button({ unblock.run {
                    client.server?.let {
                        it.hide(true, author, blockedName, false)
                        config.serverFilter(client.origin, true, author, null)
                    } ?: config.hide(true, author, null, client.origin)
                    filters++
                    cursor = null
                    retry++
                } }, enabled = !changingBlock && !unblock.busy) { Text("Unblock") }
                unblock.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            return
        }
        if (profile == null) {
            if (profileError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                InfoPanel(requireNotNull(profileError), if (profileError == "Cook not found")
                    "This cook may have left the community." else "Check your connection and try again.")
                TextButton({ cursor = null; retry++ }) { Text("Try again") }
            }
            return
        }
    } else if (search.isEmpty() && !legacy && client.server != null) {
        LaunchedEffect(client) { kitchen.serverUpdates.check() }
        key(filters) { CommunityUpdatesBanner(kitchen.serverUpdates, state, config) }
    } else if (search.isEmpty() && !legacy && state.copies.isNotEmpty()) {
        key(filters) { CommunityUpdatesBanner(kitchen.updates, state, config) }
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    // Rebuild lazy item content across identities even when the response
    // has exactly the same rows. Keep search and selection outside the grid.
    key(client.origin, actions.viewer, state.selected, legacy) {
        PullToRefreshBox(isRefreshing = busy && cursor == null && rows.isNotEmpty(), onRefresh = {
            if (!busy && !needsSignIn) { cursor = null; retry++ }
        }, modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(GridCells.Adaptive(160.dp * scale), state = list,
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item(span = full) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (author.isEmpty()) {
                            OutlinedTextField(draft, { if (it.length <= 150) draft = it }, Modifier.fillMaxWidth(),
                                singleLine = true, placeholder = { Text("Search public recipes") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submit() }),
                                trailingIcon = { IconButton({ submit() }) { Icon(Icons.Default.Search, "Search community") } },
                                shape = MaterialTheme.shapes.large)
                        } else {
                            profile?.let { cook -> CookProfile(cook, actions) { blocking = cook } }
                        }
                        if (author.isEmpty() && (search.isNotEmpty() || tag.isNotEmpty())) {
                            TextButton({ reset() }) { Text("All recipes") }
                        }
                        if (!legacy && search.isEmpty() && author.isEmpty()) {
                            Row(Modifier.horizontalScroll(sortScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((value, title) in listOf("new" to "New", "hot" to "Trending", "top" to "Top"))
                                    FeedChip(value == query.sort, title) { sort = value }
                                FeedChip(pantry, "From your pantry") { sort = "pantry" }
                                FeedChip(following, "Following") { sort = "following" }
                            }
                            if (!following && tags.isNotEmpty()) Row(Modifier.horizontalScroll(tagScroll),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                tags.forEach { (name, count) ->
                                    FeedChip(tag == name, "$name · $count") {
                                        tag = if (name == tag) "" else name
                                        draft = ""
                                    }
                                }
                            }
                        }
                    }
                }
                items(visible, key = { it.id }) { row ->
                    val saved = state.copies.containsKey(client.origin to row.id) || client.server != null && row.saved
                    PublicationCard(row, legacy, saved, pantry || legacy, actions,
                        report = { reporting = row }, hide = { hide(false, row.id, row.title, false) },
                        block = { blocking = row.author }) { routes = routes.openRecipe(row.id) }
                    if (!busy && !failed && !stalled && more != null && row.id == visible.lastOrNull()?.id)
                        LaunchedEffect(more) { cursor = more }
                }
                if (busy) item(span = full) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else if (failed) item(span = full) { CommunityError { retry++ } }
                else if (needsSignIn) item(span = full) {
                    Column {
                        InfoPanel("Follow your favorite cooks", if (client.server == null)
                            "Sign in to follow cooks and see their newest recipes here."
                            else "Connect your Community account on your kitchen server’s website to follow cooks.")
                        if (client.server == null) {
                            var login by rememberSaveable { mutableStateOf(false) }
                            Button({ login = true }) { Text("Sign in to follow") }
                            if (login) AccountDialog(kitchen.community) { login = false }
                        }
                    }
                } else {
                    if (visible.isEmpty() && candidates.isEmpty()) item(span = full) {
                        if (author.isNotEmpty()) Text(if (author == social?.viewer || profile?.own == true)
                            "You haven’t shared any public recipes yet." else "No public recipes yet.")
                        else if (following) InfoPanel("No recipes yet", "Follow a cook to see their public recipes here.")
                        else InfoPanel("No recipes found", "Try a different search or check hidden recipes in Settings.")
                    }
                    item(span = full) {
                        if (more != null) OutlinedButton({ cursor = more }) { Text("Load more") }
                        else TextButton({ cursor = null; retry++ }) { Text("Refresh recipes") }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedChip(selected: Boolean, label: String, choose: () -> Unit) {
    val bring = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    // A restored horizontal scroll offset was measured at the old text size.
    // Only refocus on a size change so scrolling through the feed stays manual.
    val scale = LocalDensity.current.fontScale
    var previousScale by rememberSaveable { mutableFloatStateOf(scale) }
    LaunchedEffect(scale) {
        val resized = previousScale != scale
        previousScale = scale
        if (resized && selected) bring.bringIntoView()
    }
    FilterChip(selected, {
        choose()
        scope.launch { bring.bringIntoView() }
    }, { Text(label) }, Modifier.bringIntoViewRequester(bring))
}

private suspend fun CommunityClient.sendReport(kitchen: Kitchen, target: ReportTarget, reason: ReportReason,
                                               note: String): ReportOutcome = when {
    legacy -> ReportOutcome.Email.also { kitchen.communityConfig.hideReported(target) }
    server == null -> kitchen.community.report(target, social?.viewer, reason, note)
    else -> server.report(target, social?.viewer, reason, note).also { kitchen.communityConfig.hideReported(target) }
}

@Composable
private fun CommunityError(retry: () -> Unit) {
    Column {
        InfoPanel("Couldn’t load Community", "Check your connection or the address in Settings. Your saved recipes are available offline.")
        TextButton(retry) { Text("Try again") }
    }
}

@Composable
private fun CommunityDetail(id: String, state: KitchenState, kitchen: Kitchen, client: CommunityClient,
                            blocked: Map<String, String>, open: (String) -> Unit, back: () -> Unit,
                            publicationChange: String?, updated: (Publication) -> Unit, actions: CommunityReactions,
                            byCook: (String) -> Unit, hide: (Boolean, String, String, Boolean) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<PublishedRecipe?>(null) }
    var failed by remember { mutableStateOf(false) }
    var filtered by remember { mutableStateOf(false) }
    var loadedChange by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(client, id, retry, publicationChange) {
        failed = false
        try {
            if (result == null || publicationChange != loadedChange) {
                val version = actions.readVersion
                val loaded = withContext(Dispatchers.IO) { client.detail(id) }
                if (loaded.listing.author.id in blocked) throw FilteredPublication()
                actions.reconcile(listOf(loaded.listing), version)
                result = loaded
                loadedChange = publicationChange
                filtered = false
            } else {
                // A rating changed. Refresh tips without replacing newer likes,
                // follows, or the recipe and photo the cook is viewing.
                val tips = client.tips(id).tips
                result = result?.copy(tips = tips.take(20))
            }
        } catch (e: CancellationException) { throw e }
        catch (_: FilteredPublication) {
            result = null
            filtered = true
        }
        catch (_: Exception) { failed = true }
    }
    var saveError by remember { mutableStateOf<String?>(null) }
    var uncertain by remember { mutableStateOf<String?>(null) }
    fun save(data: PublishedRecipe, attempt: String? = null) {
        saveError = null
        uncertain = null
        if (client.server == null) kitchen.savePublication(data, client, open)
        else kitchen.saveFromServer(client.server, data, { localId ->
            updated(data.listing.copy(saved = true))
            open(localId)
        }, attempt, { uncertain = it }) { saveError = it }
    }
    uncertain?.let { attempt ->
        AlertDialog(onDismissRequest = { uncertain = null }, title = { Text("Check your kitchen") },
            text = { Text("The server may have saved this recipe. Check Recipes before retrying. Saving again could create a duplicate.") },
            dismissButton = { TextButton({ uncertain = null }) { Text("Cancel") } },
            confirmButton = { TextButton({ result?.let { save(it, attempt) } }, enabled = !state.busy) { Text("Save again") } })
    }
    val saved = result?.serverRecipeId?.let(state.serverRecipes::get) ?: state.copies[client.origin to id]?.recipe
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(back, enabled = !state.busy) { Text("Back to recipes") }
        Spacer(Modifier.weight(1f))
        if (saved != null) Button({ open(saved) }) { Text("Open saved copy") }
        else result?.let { data ->
            Button({ save(data) }, enabled = !state.busy) { Text(if (data.serverRecipeId == null) "Save recipe" else "Download saved copy") }
        }
    }
    saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (filtered) InfoPanel("Recipe hidden", "This recipe was hidden by the Community content filter.")
    else if (failed) CommunityError { retry++ }
    else if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    result?.let { data ->
        val recipe = data.recipe
        val cook = data.listing.author
        val social = client.social.takeUnless { data.legacy }
        val viewer = data.viewer
        val own = viewer?.own == true || cook.own || social?.viewer == cook.id
        val config = kitchen.communityConfig
        var report by remember { mutableStateOf<ReportTarget?>(null) }
        var blocking by remember { mutableStateOf<PublicCook?>(null) }
        var reported by remember { mutableStateOf(config.reportedTips(client.origin)) }
        report?.let { target ->
            ReportDialog(target, { handled ->
                report = null
                if (handled && target.tip == null) hide(false, id, recipe.title, true)
                if (handled && target.tip != null) reported = config.reportedTips(client.origin)
            }, emailOnly = client.legacy) { reason, note ->
                client.sendReport(kitchen, target, reason, note)
            }
        }
        blocking?.let { author ->
            ConfirmBlock(author, { blocking = null }) {
                blocking = null
                hide(true, author.id, author.name, false)
            }
        }
        val match = remember(data.listing, recipe, state.items) {
            if (client.server != null && !data.legacy) data.listing.pantry
            else CommunityPantry.match(data.listing.ingredients.ifEmpty { recipe.ingredients.map { it.name } },
                CommunityPantry.stock(state.items))
        }
        Column(Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 720.dp)
            .fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val height = if (data.image == null && data.listing.photo.isBlank()) 120.dp else 240.dp
            CommunityPhoto(data.listing.photo, data.image, Modifier.fillMaxWidth().height(height)
                .clip(MaterialTheme.shapes.extraLarge), 1600)
            Text(recipe.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (client.legacy) Text("By " + cook.name)
                else TextButton({ byCook(cook.id) }) { Text("By " + cook.name) }
                CommunityShareLink(data.listing, client.origin)
            }
            Text(listOfNotNull(recipe.servings?.let { "Serves $it" }, recipe.totalTimeMinutes?.let(::communityTime))
                .joinToString(" · "), color = MaterialTheme.colorScheme.primary)
            if (!data.legacy) {
                val listing = actions.listing(data.listing)
                val likes = if (listing.likes == 1) "1 like" else "${listing.likes} likes"
                Text("$likes · ${listing.made} made" + (listing.rating?.let { " · ★ ${communityRating(it)}" } ?: ""))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LikeButton(actions, listing)
                    if (!own) FollowButton(actions, cook.copy(followed = viewer?.following ?: cook.followed))
                }
            }
            if (recipe.summary.isNotEmpty()) Text(recipe.summary)
            if (recipe.tags.isNotEmpty()) Text(recipe.tags.joinToString(" · "))
            CommunityIngredients(recipe.ingredients, match)
            SectionTitle("Steps")
            recipe.steps.forEachIndexed { i, step -> Text("${i + 1}. ${step.text}") }
            recipe.publicSourceUrl()?.let { link ->
                CommunityResource(RecipeWeb.link(link)?.host ?: link, link)
            }
            if (!data.legacy && social == null && !own) {
                OutlinedButton({ actions.prompt = true }) { Text("I made this") }
            }
            if (social != null) RatingCard(social, data) { changed ->
                result?.let { latest ->
                    val listing = latest.listing.copy(made = changed.listing.made, rating = changed.listing.rating)
                    result = latest.copy(listing = listing, tips = changed.tips,
                        viewer = latest.viewer?.copy(made = changed.viewer?.made))
                    updated(listing)
                    retry++
                }
            }
            if (!client.legacy) key(data.tips, viewer?.made) {
                CookingTips(client, data, blocked, reported, byCook,
                    { report = ReportTarget(data.origin, data.listing, it) }, { blocking = it })
            }
            if (own) {
                if (client.server == null) OwnRecipeActions(state, kitchen, data)
                else if (social?.viewer == data.listing.author.id)
                    ServerOwnerActions(client.server, state, kitchen, data.listing)
            } else {
                TextButton({ report = ReportTarget(data.origin, data.listing, legacy = data.legacy) }) { Text("Report recipe") }
                TextButton({ hide(false, id, recipe.title, false) }) { Text("Hide recipe") }
                if (cook.id.isNotBlank()) TextButton({ blocking = cook }) { Text("Block cook") }
            }
        }
    }
}
