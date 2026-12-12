package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun CommunityPreferences() {
    val context = LocalContext.current
    val config = remember { CommunityConfig(context) }
    var origin by remember { mutableStateOf(config.origin) }
    var address by rememberSaveable { mutableStateOf(origin.takeUnless { it == COMMUNITY }.orEmpty()) }
    var refresh by remember { mutableIntStateOf(0) }
    val valid = communityOrigin(address)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Browse public recipes without an account. Only Community searches and browsing requests go to the service. Pantry matching and saved copies stay in your kitchen.")
        OutlinedTextField(address, { if (it.length <= 512) address = it }, Modifier.fillMaxWidth(),
            label = { Text("Custom community address") }, placeholder = { Text("https://…") },
            isError = valid == null, singleLine = true)
        Text(if (valid == null) "Enter a public HTTPS address." else "Leave empty for Sous Chef Community.")
        Button({ config.select(address); origin = config.origin }, enabled = valid != null && valid != origin) {
            Text("Save address")
        }
        SectionTitle("Blocked cooks and hidden recipes")
        Text("These filters apply on this device for the selected community.")
        key(origin, refresh) {
            for (cooks in listOf(true, false)) {
                val rows = remember { config.hidden(cooks) }
                if (rows.isEmpty()) Text(if (cooks) "No blocked cooks" else "No hidden recipes")
                rows.forEach { (id, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f))
                        TextButton({ config.hide(cooks, id, null); refresh++ }) {
                            Text(if (cooks) "Unblock" else "Show again")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CommunityScreen(state: KitchenState, kitchen: Kitchen, open: (String) -> Unit) {
    val context = LocalContext.current
    val config = remember { CommunityConfig(context) }
    val origin = config.origin
    key(origin) {
        val client = remember { CommunityClient(origin, context.cacheDir) }
        CommunityBrowser(state, kitchen, client, config, open)
    }
}

@Composable
internal fun CommunityBrowser(state: KitchenState, kitchen: Kitchen, client: CommunityClient,
                              config: CommunityConfig, open: (String) -> Unit) {
    var selected by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("new") }
    var search by rememberSaveable { mutableStateOf("") }
    var draft by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf("") }
    var filters by remember { mutableIntStateOf(0) }
    var tags by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    var retry by remember { mutableIntStateOf(0) }
    val blocked = remember(filters) { config.hidden(true) }
    val hidden = remember(filters) { config.hidden(false) }
    val focus = LocalFocusManager.current
    fun reset() { author = ""; search = ""; draft = ""; tag = "" }
    fun submit() {
        focus.clearFocus()
        search = draft.trim()
        tag = ""
        author = ""
    }
    val query = Feed(sort, search, author, tag)
    var rows by remember(query) { mutableStateOf<List<Publication>>(emptyList()) }
    var cursor by remember(query) { mutableStateOf<String?>(null) }
    var more by remember(query) { mutableStateOf<String?>(null) }
    var busy by remember(query) { mutableStateOf(true) }
    var failed by remember(query) { mutableStateOf(false) }
    var profile by remember(author) { mutableStateOf<PublicCook?>(null) }
    val list = key(query) { rememberLazyListState() }

    LaunchedEffect(client, retry) {
        try { tags = withContext(Dispatchers.IO) { client.tags() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Tags are optional. */ }
    }
    LaunchedEffect(client, author, retry) {
        if (author.isNotEmpty()) {
            try { profile = withContext(Dispatchers.IO) { client.cook(author) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Still show this cook's recipes. */ }
        }
    }
    LaunchedEffect(client, query, cursor, retry) {
        busy = true
        failed = false
        try {
            val page = withContext(Dispatchers.IO) { client.page(query, cursor) }
            rows = (if (cursor == null) page.rows else rows + page.rows).distinctBy { it.id }
            more = page.cursor
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }
    BackHandler(selected.isNotEmpty() || author.isNotEmpty() || search.isNotEmpty() || tag.isNotEmpty()) {
        if (selected.isNotEmpty()) selected = "" else reset()
    }
    if (selected.isNotEmpty()) {
        key(selected) {
            CommunityDetail(selected, state, kitchen, client, blocked, open,
                back = { selected = "" }, byCook = { reset(); author = it; selected = "" },
                hide = { cooks, id, label ->
                    config.hide(cooks, id, label)
                    filters++
                    if (cooks && author == id) reset()
                    selected = ""
                })
        }
        return
    }

    val visible = rows.filterNot { it.author.id in blocked || it.id in hidden }
    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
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
                }
            }
            if (author.isNotEmpty() || search.isNotEmpty() || tag.isNotEmpty()) {
                TextButton({ reset() }) { Text("All recipes") }
            }
            if (search.isEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((value, title) in listOf("new" to "New", "hot" to "Trending", "top" to "Most liked"))
                        FilterChip(value == sort, { sort = value }, { Text(title) })
                }
                if (author.isEmpty() && tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.forEach { (name, count) ->
                        FilterChip(tag == name, { tag = if (name == tag) "" else name; draft = "" },
                            { Text("$name · $count") })
                    }
                }
            }
        }
        items(visible, key = { it.id }) { publication ->
            val saved = state.communityLinks[client.origin to publication.id]
            PublicationCard(publication, state.items, saved != null) { selected = publication.id }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (failed) item { CommunityError { retry++ } }
        else {
            if (visible.isEmpty()) item { InfoPanel("No recipes found", "Try a different search or check hidden recipes in Settings.") }
            item {
                if (more != null) OutlinedButton({ cursor = more }) { Text("Load more") }
                else TextButton({ cursor = null; retry++ }) { Text("Refresh recipes") }
            }
        }
    }
}

@Composable
private fun PublicationCard(row: Publication, stock: List<Food>, saved: Boolean, select: () -> Unit) {
    val context = LocalContext.current
    val match by produceState<Int?>(null, row.ingredients, stock) {
        if (row.ingredients.isNotEmpty() && stock.any { !it.shopping && !it.out }) {
            value = withContext(Dispatchers.Default) {
                val matcher = IngredientMatch(context.assets)
                val available = stock.filter { !it.shopping && !it.out }
                row.ingredients.count { name ->
                    val line = Ingredient(name)
                    available.any { matcher.asWritten(it.name, line) || matcher.whole(it.name, line) }
                }
            }
        } else value = null
    }
    Surface(onClick = select, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (row.photo.isNotBlank()) {
                val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, row.photo) {
                    try {
                        value = withContext(Dispatchers.IO) {
                            PhotoCodec.decode(RecipeWeb.photo(row.photo), 720).asImageBitmap()
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { value = null }
                }
                image?.let { Image(it, null, Modifier.fillMaxWidth().height(158.dp), contentScale = ContentScale.Crop) }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("By " + row.author.name + (row.minutes?.let { " · $it min" } ?: ""),
                    color = MaterialTheme.colorScheme.primary)
                if (row.description.isNotEmpty()) Text(row.description, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text("${row.likes} likes · ${row.saves} saves · ${row.made} made" +
                    (row.rating?.let { " · ★ $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                match?.let { Text("$it of ${row.ingredients.size} ingredients on hand") }
                if (saved) Text("In your recipes", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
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
                            byCook: (String) -> Unit, hide: (Boolean, String, String) -> Unit) {
    var retry by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<PublishedRecipe?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(client, id, retry) {
        failed = false
        try {
            result = withContext(Dispatchers.IO) { client.detail(id) }.also { require(it.listing.author.id !in blocked) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val saved = state.communityLinks[client.origin to id]
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(back, enabled = !state.busy) { Text("Back to recipes") }
        Spacer(Modifier.weight(1f))
        if (saved != null) Button({ open(saved) }) { Text("Open saved copy") }
        else result?.let { data ->
            Button({ kitchen.savePublication(data, open) }, enabled = !state.busy) { Text("Save recipe") }
        }
    }
    if (failed) CommunityError { retry++ }
    else if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    result?.let { data ->
        val recipe = data.recipe
        val cook = data.listing.author
        val plan = remember(recipe, state.items) { kitchen.preview(recipe, 1.0, state.items) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            data.image?.let { bytes ->
                val image = remember(bytes) { PhotoCodec.decode(bytes, 960).asImageBitmap() }
                Image(image, null, Modifier.fillMaxWidth().heightIn(max = 250.dp), contentScale = ContentScale.Fit)
            }
            Text(recipe.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            TextButton({ byCook(cook.id) }) { Text("By " + cook.name) }
            Text(listOfNotNull(recipe.servings?.let { "Serves $it" }, recipe.totalTimeMinutes?.let { "$it min" },
                plan.label).joinToString(" · "), color = MaterialTheme.colorScheme.primary)
            if (recipe.summary.isNotEmpty()) Text(recipe.summary)
            if (recipe.tags.isNotEmpty()) Text(recipe.tags.joinToString(" · "))
            SectionTitle("Ingredients")
            recipe.ingredients.forEach { Text(it.line()) }
            SectionTitle("Steps")
            recipe.steps.forEachIndexed { i, step -> Text("${i + 1}. ${step.text}") }
            if (recipe.sourceURL.isNotEmpty()) Text(recipe.sourceURL)
            val tips = data.tips.filter { it.author.id !in blocked }
            if (tips.isNotEmpty()) SectionTitle("Cooking tips")
            tips.forEach { Text("${it.author.name} · ★ ${it.rating}\n${it.text}") }
            TextButton({ hide(false, id, recipe.title) }) { Text("Hide recipe") }
            TextButton({ hide(true, cook.id, cook.name) }) { Text("Block cook") }
        }
    }
}
