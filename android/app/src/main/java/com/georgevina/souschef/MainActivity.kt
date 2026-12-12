package com.georgevina.souschef

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

class MainActivity : ComponentActivity() {
    private var timerRequest by mutableStateOf<String?>(null)

    private val kitchen by viewModels<Kitchen>()
    private val incoming get() = kitchen.incomingRecipes

    private fun showMessage(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun receive(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.recipeInput()
            when {
                kitchen.state.value.syncing -> showMessage("Finish switching kitchens, then share again.")
                text == null -> showMessage("Share a recipe link or up to 50,000 characters of recipe text.")
                text in incoming -> Unit
                incoming.size >= 12 -> showMessage("Review your pending recipes before sharing more.")
                else -> incoming.add(text)
            }
        }
        if (intent.action == TimerAlerts.OPEN) {
            timerRequest = intent.getStringExtra(TimerAlerts.TIMER_ID)
            intent.removeExtra(TimerAlerts.TIMER_ID)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) receive(intent)
        setContent {
            val state by kitchen.state.collectAsStateWithLifecycle()
            LaunchedEffect(incoming.firstOrNull(), state.busy, state.placement, state.error) {
                if (state.busy || state.error || state.placement == null) return@LaunchedEffect
                val text = incoming.firstOrNull() ?: return@LaunchedEffect
                kitchen.acceptShare(text) { accepted ->
                    incoming.remove(text)
                    if (!accepted) showMessage("Review your pending recipes before sharing more.")
                }
            }
            LaunchedEffect(timerRequest, state.busy, state.placement) {
                val id = timerRequest ?: return@LaunchedEffect
                if (!state.busy && state.placement != null) {
                    state.session?.takeIf { session -> !session.showing && session.timers.any { it.id == id } }
                        ?.let { kitchen.session(it.copy(showing = true)) }
                    timerRequest = null
                }
            }
            SousChef(kitchen)
        }
    }
}

private enum class Page { Pantry, Recipes, Cook, Shopping, Household }

@Composable
fun SousChef(kitchen: Kitchen = viewModel()) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFF88DFB5), onPrimary = Color(0xFF003923),
        primaryContainer = Color(0xFF15523D), onPrimaryContainer = Color(0xFFC2F5D9),
        secondaryContainer = Color(0xFF274C3E), onSecondaryContainer = Color(0xFFCEF3DF),
        background = Color(0xFF101613), surface = Color(0xFF19221D)
    ) else lightColorScheme(
        primary = Color(0xFF006A47), primaryContainer = Color(0xFFD8F3E3),
        onPrimaryContainer = Color(0xFF124630), secondaryContainer = Color(0xFFD8F3E3),
        onSecondaryContainer = Color(0xFF124630), background = Color(0xFFF7F8F2),
        surface = Color.White, onSurface = Color(0xFF1B3025)
    )
    val state by kitchen.state.collectAsStateWithLifecycle()
    if (state.placement != null || state.error) key(state.selected) {
        CompositionLocalProvider(LocalPhotos provides if (state.placement == null) null else kitchen.photos) {
            val saved = rememberSaveableStateHolder()
            val current = state.session?.takeIf { it.showing }
            val cooking = current?.let { session -> state.recipes.find { it.id == session.recipeId } }
            LifecycleResumeEffect(Unit) {
                kitchen.refreshTimers()
                onPauseOrDispose {}
            }
            if (current != null && cooking != null) {
                MaterialTheme(colorScheme = colors) { CookMode(current, cooking, state, kitchen) }
            } else {
                // Opening a timer while editing must not discard a draft.
                saved.SaveableStateProvider("kitchen") { KitchenScreens(kitchen, state, colors) }
            }
        }
    }
}

@Composable
private fun KitchenScreens(kitchen: Kitchen, state: KitchenState, colors: ColorScheme) {
    var page by rememberSaveable { mutableStateOf(Page.Pantry) }
    var recipeId by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var planning by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var writing by rememberSaveable { mutableStateOf(false) }
    val tabs = rememberSaveableStateHolder()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember(context) { PantrySettings(context) }
    var soon by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<Place?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        onPauseOrDispose {}
    }
    val shopping = page == Page.Shopping
    val visible = state.items.filter { it.shopping == shopping }
    val ready = !state.busy && !state.error
    MaterialTheme(colorScheme = colors) {
        val recipe = state.recipes.firstOrNull { it.id == recipeId }
        if (writing && (recipeId == null || recipe != null)) {
            RecipeEditor(recipe, state, { writing = false }) { result ->
                kitchen.saveRecipe(result) { writing = false; recipeId = result.id }
            }
            return@MaterialTheme
        }
        val shared = if (importing) null else state.sharedRecipe
        if ((importing || shared != null) && editing == null && !reviewing && !planning && state.placement != null) {
            key(shared?.id) {
                RecipeImportView(shared, state, kitchen, close = {
                    if (shared != null) kitchen.discardShare(shared.id) else importing = false
                }, saved = {
                    importing = false
                    page = Page.Recipes
                    recipeId = it.id
                })
            }
            return@MaterialTheme
        }
        if (recipe != null) {
            RecipeDetail(recipe, state, kitchen, { recipeId = null }, { writing = true })
            return@MaterialTheme
        }
        if (planning && state.placement != null) {
            WeekPlanner(state, today, kitchen, { planning = false }) { recipeId = it.id }
            return@MaterialTheme
        }
        if (reviewing && shopping) {
            PurchaseReview(visible.filter { it.checked }, state, { reviewing = false }) { purchases ->
                kitchen.putAway(purchases) { reviewing = false }
            }
            return@MaterialTheme
        }
        editing?.let { id ->
            val original = state.items.find { it.id == id }
            if (state.placement != null && (id == "new" || original != null)) {
                FoodEditor(original, shopping, if (shopping) null else filter, state, today,
                    dismiss = { editing = null },
                    save = { item, wasted ->
                        kitchen.save(item, wasted) {
                            if (!shopping) { query = ""; soon = false; if (filter != null) filter = item.place }
                            editing = null
                        }
                    },
                    remove = { original?.let(kitchen::delete); editing = null },
                    buy = { item -> kitchen.save(item.asPurchase()); editing = null; page = Page.Shopping }
                )
                return@MaterialTheme
            }
        }
        Scaffold(modifier = if (shopping) Modifier.imePadding() else Modifier,
            bottomBar = {
                Column {
                    ResumeBar(state, kitchen)
                    NavigationBar(containerColor = colors.surface) {
                        Page.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = page == tab,
                                onClick = { page = tab; query = "" },
                                label = { Text(tab.name) },
                                icon = {
                                    Icon(when (tab) {
                                        Page.Pantry -> Icons.Default.Home
                                        Page.Recipes -> Icons.AutoMirrored.Filled.List
                                        Page.Cook -> Icons.Default.Star
                                        Page.Shopping -> Icons.Default.ShoppingCart
                                        Page.Household -> Icons.Default.Person
                                    }, null)
                                }
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if ((page == Page.Pantry || page == Page.Recipes) && ready) {
                    val label = if (page == Page.Recipes) "Add recipe" else "Add food"
                    ExtendedFloatingActionButton(
                        onClick = { if (page == Page.Recipes) writing = true else editing = "new" }, containerColor = colors.primary,
                        modifier = Modifier.semantics { contentDescription = label },
                        contentColor = colors.onPrimary, icon = { Icon(Icons.Default.Add, null) },
                        text = { Text(label) }
                    )
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.sous_chef), null, Modifier.size(32.dp))
                    Text("Sous Chef", Modifier.padding(start = 9.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(when {
                        state.selected == "local" -> "On this device"
                        state.syncing -> "Syncing…"
                        state.pending > 0 -> "Test · " + state.pending + " pending"
                        else -> "Test kitchen"
                    }, color = colors.primary, style = MaterialTheme.typography.labelMedium)
                }
                if (shopping && !state.error) {
                    tabs.SaveableStateProvider("shopping") {
                        ShoppingScreen(state, kitchen, today, { reviewing = true }, { editing = it })
                    }
                    return@Column
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(page.name, Modifier.weight(1f).padding(vertical = 12.dp),
                        style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold)
                    if (page == Page.Recipes) OutlinedButton({ importing = true }, enabled = ready) {
                        Text("Import recipe")
                    }
                }
                if (page == Page.Household) {
                    Household(kitchen, state)
                } else if (state.error) {
                    Text("Couldn’t access your kitchen. Check device storage and try again.")
                    TextButton(onClick = { kitchen.reload() }) { Text("Reload kitchen") }
                } else if (page == Page.Cook) {
                    tabs.SaveableStateProvider("cook") {
                        CookList(state, today, settings.days, kitchen, { planning = true }) { recipeId = it.id }
                    }
                } else if (page == Page.Recipes) {
                    tabs.SaveableStateProvider("recipes") {
                        RecipeLibrary(state, { recipeId = it.id }, { kitchen.saveRecipe(it) })
                    }
                } else {
                    key(page) {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 104.dp)) {
                            if (visible.isNotEmpty()) item {
                                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                                    placeholder = { Text("Search your pantry") }, singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, null) },
                                    shape = RoundedCornerShape(18.dp))
                                PantryControls(visible, today, state.outcomes.tally(today), settings, filter, soon) { place, useSoon ->
                                    filter = place
                                    soon = useSoon
                                }
                            }
                            val rows = pantryRows(visible, query, filter, soon, settings.sort, today, settings.days)
                            if (rows.isEmpty() && !state.busy) item {
                                val noMatches = visible.isNotEmpty()
                                val title = when {
                                    noMatches -> "No matches"
                                    else -> "What’s in your kitchen?"
                                }
                                val hint = when {
                                    noMatches -> "Try another name or storage location."
                                    else -> "Add your first food to track how much you have and when to use it."
                                }
                                InfoPanel(title, hint)
                                if (noMatches) TextButton(onClick = { query = ""; filter = null; soon = false }) { Text("Show all") }
                            }
                            val groups = rows.groupBy {
                                when {
                                    soon -> "Use soon"
                                    it.out -> "Out of stock"
                                    else -> it.place.name
                                }
                            }
                            for ((heading, foods) in groups) {
                                if (heading.isNotEmpty()) item { SectionTitle(heading) }
                                items(foods, key = { it.id }) { item ->
                                    PantryRow(item, today, ready, kitchen) { editing = item.id }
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
internal fun InfoPanel(title: String, hint: String) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.primaryContainer, RoundedCornerShape(24.dp)).padding(22.dp)) {
        Text(title, color = colors.onPrimaryContainer, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(hint, color = colors.onPrimaryContainer)
    }
}

@Composable
private fun PantryRow(item: Food, today: LocalDate, ready: Boolean, kitchen: Kitchen, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(enabled = ready, onClick = edit).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            KitchenPhoto(item.photo, 200, Modifier.padding(end = 12.dp).size(56.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val description = listOf(item.brand, item.category).filter(String::isNotBlank).joinToString(" · ")
                if (description.isNotEmpty()) Text(description, style = MaterialTheme.typography.bodySmall)
                if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall)
                val days = item.expires?.takeUnless { item.out }?.let { ChronoUnit.DAYS.between(today, it) }
                val expiry = when (days) {
                    null -> ""
                    0L -> " · Expires today"
                    1L -> " · Expires tomorrow"
                    else -> if (days < 0) " · Expired" else " · Use by " + item.expires?.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))
                }
                Text(item.place.name + expiry, style = MaterialTheme.typography.bodySmall,
                    color = if (days != null && days <= 1) colors.error else colors.onSurfaceVariant)
            }
            Text(if (item.out) "Out" else item.amount, Modifier.padding(start = 8.dp).widthIn(max = 112.dp),
                color = colors.primary, fontWeight = FontWeight.SemiBold)
            StockActions(item, today, ready, kitchen)
        }
    }
}
