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
internal fun CommunityPreferences(account: CommunityAccount, config: CommunityConfig, showingFilters: Boolean,
                                  openFilters: () -> Unit) {
    val status by account.state.collectAsStateWithLifecycle()
    val origin = status.origin
    var address by rememberSaveable(origin) { mutableStateOf(origin.takeUnless { it == COMMUNITY }.orEmpty()) }
    val scroll = rememberScrollState()
    if (showingFilters) {
        key(origin) { CommunityFilters(config, origin) }
        return
    }
    val valid = communityOrigin(address)
    Column(Modifier.verticalScroll(scroll).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccountButton(account)
        Text("Browse and save public recipes without an account. Searches go to the selected service. Direct browsing matches pantry items on this device. Server browsing uses your kitchen server.")
        SectionTitle("Safety")
        val blocked = remember(origin) { config.hidden(true, origin).size }
        val hidden = remember(origin) { config.hidden(false, origin).size }
        Surface(onClick = openFilters, shape = MaterialTheme.shapes.large) {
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
    change.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val blocked = remember(refresh) { config.hidden(true, origin).toList().sortedBy { it.second.lowercase() } }
    val hidden = remember(refresh) { config.hidden(false, origin).toList().sortedBy { it.second.lowercase() } }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
    if (companion && !direct) {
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
        if (companion) TextButton({ direct = false }) { Text("Return to server Community") }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommunityBrowser(state: KitchenState, kitchen: Kitchen, client: CommunityClient,
                              config: CommunityConfig, share: ShareEvent? = null, open: (String) -> Unit) {
    val legacy by client.compatibility.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable(client.social?.viewer) { mutableStateOf("new") }
    var search by rememberSaveable { mutableStateOf("") }
    var draft by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf("") }
    var filters by remember { mutableIntStateOf(0) }
    var tags by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    var retry by remember { mutableIntStateOf(0) }
    val filterScope = rememberCoroutineScope()
    var localOnly by remember { mutableStateOf(false) }
    val blocked = remember(filters) { config.hidden(true, client.origin) }
    val hidden = remember(filters) { config.hidden(false, client.origin) }
    val focus = LocalFocusManager.current
    fun reset() { author = ""; search = ""; draft = ""; tag = "" }
    fun submit() {
        focus.clearFocus()
        search = draft.trim()
        author = ""
    }
    LaunchedEffect(draft) {
        if (draft.isNotEmpty()) delay(450)
        search = draft.trim()
    }
    val social = client.social.takeUnless { legacy }
    val following = !legacy && sort == "following" && search.isEmpty() && author.isEmpty()
    val needsSignIn = following && social == null
    val pantry = !legacy && sort == "pantry" && search.isEmpty() && author.isEmpty()
    val query = when {
        search.isNotEmpty() -> Feed(search = search)
        following -> Feed("following")
        author.isNotEmpty() -> Feed(if (sort == "following" || sort == "pantry") "new" else sort, author = author)
        else -> Feed(if (legacy) "new" else sort, tag = if (legacy) "" else tag)
    }
    var rows by remember(client, query) { mutableStateOf<List<Publication>>(emptyList()) }
    var cursor by remember(client, query) { mutableStateOf<String?>(null) }
    var more by remember(client, query) { mutableStateOf<String?>(null) }
    var busy by remember(client, query) { mutableStateOf(true) }
    var failed by remember(client, query) { mutableStateOf(false) }
    var profile by remember(client, author) { mutableStateOf<PublicCook?>(null) }
    fun update(row: Publication) {
        rows = rows.map { if (it.id == row.id) row else it }
    }
    val list = key(query) { rememberLazyGridState() }
    val sortScroll = rememberScrollState()
    val tagScroll = rememberScrollState()

    var observed by remember { mutableStateOf(share?.operation) }
    LaunchedEffect(share) {
        if (share != null && share.operation != observed) {
            observed = share.operation
            if (share.visibility == null && selected == share.id) selected = ""
            if (share.visibility != ShareVisibility.Public) rows = rows.filterNot { it.id == share.id }
            cursor = null
            retry++
        }
    }
    LaunchedEffect(client, retry, legacy) {
        if (legacy) return@LaunchedEffect
        try { tags = withContext(Dispatchers.IO) { client.tags() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Tags are optional. */ }
    }
    LaunchedEffect(client, author, retry, legacy) {
        if (!legacy && author.isNotEmpty()) {
            try { profile = withContext(Dispatchers.IO) { client.cook(author) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Still show this cook's recipes. */ }
        }
    }
    var stalled by remember(client, query) { mutableStateOf(false) }
    val loaded = remember(client, query, retry) { mutableSetOf<String>() }
    LaunchedEffect(client, query, cursor, retry, needsSignIn) {
        if (needsSignIn) {
            busy = false
            return@LaunchedEffect
        }
        busy = true
        failed = false
        try {
            val seen = if (cursor == null) emptySet() else rows.mapTo(mutableSetOf()) { it.id }
            val page = withContext(Dispatchers.IO) {
                client.visiblePage(query, cursor, seen, blocked.keys, hidden.keys)
            }
            rows = (if (cursor == null) page.rows else rows + page.rows).distinctBy { it.id }
            cursor?.let(loaded::add)
            stalled = page.rows.isEmpty()
            more = page.cursor?.takeUnless { it in loaded }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }
    BackHandler(selected.isNotEmpty() || author.isNotEmpty() || search.isNotEmpty() || tag.isNotEmpty()) {
        if (selected.isNotEmpty()) selected = "" else reset()
    }
    fun hide(cooks: Boolean, id: String, label: String, reported: Boolean) {
        config.hide(cooks, id, label, client.origin)
        client.server?.takeUnless { client.legacy }?.let { server ->
            if (reported) config.serverFilter(server.origin, cooks, id, label)
            else filterScope.launch {
                try {
                    server.hide(cooks, id, label, true)
                    config.serverFilter(server.origin, cooks, id, label)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { localOnly = true }
            }
        }
        filters++
        if (cooks && author == id) reset()
        selected = ""
    }
    val candidates = remember(rows, blocked, hidden) { rows.filterNot { it.author.id in blocked || it.id in hidden } }
    val visible = if (legacy || pantry && client.server == null) key(client, query, legacy) {
        val ranked by produceState(emptyList<Publication>(), candidates, state.items) {
            value = withContext(Dispatchers.Default) {
                if (legacy) CommunityPantry.withMatches(candidates, state.items)
                else CommunityPantry.rank(candidates, state.items)
            }
        }
        ranked.filterNot { it.author.id in blocked || it.id in hidden }
    } else candidates
    if (selected.isNotEmpty() && selected !in hidden) {
        key(client, selected) {
            CommunityDetail(selected, state, kitchen, client, blocked, open,
                publicationChange = share?.takeIf { it.id == selected && it.visibility != null }?.operation,
                updated = ::update, followed = { cook ->
                    if (author == cook.id) profile = cook
                    if (following && !cook.followed) rows = rows.filterNot { it.author.id == cook.id }
                }, back = { selected = "" }, byCook = { reset(); author = it; selected = "" },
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
    if (search.isEmpty() && !legacy && client.server != null) {
        LaunchedEffect(client) { kitchen.serverUpdates.check() }
        key(filters) { CommunityUpdatesBanner(kitchen.serverUpdates, state, config) }
    } else if (search.isEmpty() && !legacy && state.copies.isNotEmpty()) {
        key(filters) { CommunityUpdatesBanner(kitchen.updates, state, config) }
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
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
                        profile?.let {
                            SectionTitle(it.name)
                            if (it.bio.isNotBlank()) Text(it.bio)
                            Text("${it.recipes} recipes · ${it.followers} followers")
                            if (social != null) FollowButton(social, it) { changed -> profile = changed }
                        }
                    }
                    if (author.isNotEmpty() || search.isNotEmpty() || tag.isNotEmpty()) {
                        TextButton({ reset() }) { Text("All recipes") }
                    }
                    if (!legacy && search.isEmpty()) {
                        Row(Modifier.horizontalScroll(sortScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((value, title) in listOf("new" to "New", "hot" to "Trending", "top" to "Top"))
                                FeedChip(value == query.sort, title) { sort = value }
                            if (author.isEmpty()) {
                                FeedChip(pantry, "From your pantry") { sort = "pantry" }
                                FeedChip(following, "Following") { sort = "following" }
                            }
                        }
                        if (!following && author.isEmpty() && tags.isNotEmpty()) Row(Modifier.horizontalScroll(tagScroll),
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
                PublicationCard(row, legacy, saved, pantry || legacy, social, ::update,
                    report = { reporting = row }, hide = { hide(false, row.id, row.title, false) },
                    block = { blocking = row.author }) { selected = row.id }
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
                    if (following) InfoPanel("No recipes yet", "Follow a cook to see their public recipes here.")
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

@Composable
private fun FeedChip(selected: Boolean, label: String, choose: () -> Unit) {
    val bring = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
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
                            publicationChange: String?, updated: (Publication) -> Unit, followed: (PublicCook) -> Unit,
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
                result = withContext(Dispatchers.IO) { client.detail(id) }.also { require(it.listing.author.id !in blocked) }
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
        val own = viewer?.own == true || social?.viewer == cook.id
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
                CommunityShareLink(data.listing)
            }
            Text(listOfNotNull(recipe.servings?.let { "Serves $it" }, recipe.totalTimeMinutes?.let { "$it min" }).joinToString(" · "), color = MaterialTheme.colorScheme.primary)
            if (!client.legacy) Text("${data.listing.likes} likes · ${data.listing.made} made" +
                (data.listing.rating?.let { " · ★ $it" } ?: ""))
            if (social != null && viewer != null) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LikeButton(social, data.listing) { row ->
                        result?.let { latest ->
                            val listing = latest.listing.copy(likes = row.likes, liked = row.liked)
                            result = latest.copy(listing = listing)
                            updated(listing)
                        }
                    }
                    if (!own) FollowButton(social, cook.copy(followed = viewer.following)) { changed ->
                        result = result?.let { it.copy(viewer = it.viewer?.copy(following = changed.followed)) }
                        followed(changed)
                    }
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
