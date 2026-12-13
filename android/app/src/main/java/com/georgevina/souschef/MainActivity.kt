package com.georgevina.souschef

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

class MainActivity : ComponentActivity() {
    // Keep the kitchen and setup preferences on this application's storage.
    // The default factory can retain another Application across test runs.
    private val kitchen by viewModels<Kitchen> {
        androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(application)
    }

    private fun showMessage(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun receive(intent: Intent) {
        AppleCommunity.callback(intent)?.let { callback ->
            if (this.intent === intent) setIntent(Intent(Intent.ACTION_MAIN))
            if (!kitchen.community.returnFromApple(callback)) showMessage("Start Sign in with Apple again in Community.")
            return
        }
        kitchen.setup.onLaunch(intent.action)
        val text = intent.recipeInput()
        if (KitchenInvitation.receive(intent, text) { invite ->
            when {
                invite == null -> showMessage("Open one complete Sous Chef invitation link.")
                kitchen.state.value.syncing -> showMessage("Finish syncing, then open this invitation again.")
                kitchen.invitation.value == null -> kitchen.invitation.value = invite
                kitchen.invitation.value?.code != invite.code -> showMessage("Review the first invitation before opening another.")
            }
        }) {
            if (this.intent === intent) setIntent(Intent(Intent.ACTION_MAIN))
            return
        }
        if (CommunityLink.receive(intent, text) { id ->
            when {
                id == null -> showMessage("Open one complete Sous Chef recipe link.")
                kitchen.state.value.syncing -> showMessage("Finish syncing, then open this recipe again.")
                else -> kitchen.navigate(KitchenRequest(KitchenLink.Community, publication = id))
            }
        }) {
            if (this.intent === intent) setIntent(Intent(Intent.ACTION_MAIN))
            return
        }
        KitchenRequest.from(intent)?.let(kitchen::navigate)
        if (intent.action == Intent.ACTION_SEND) {
            when {
                kitchen.state.value.syncing -> showMessage("Finish switching kitchens, then share again.")
                text == null -> showMessage("Share a recipe link or up to 50,000 characters of recipe text.")
                !kitchen.queueShare(text) -> showMessage("Review your pending recipes before sharing more.")
            }
        }
        if (intent.action == TimerAlerts.OPEN) {
            intent.getStringExtra(TimerAlerts.TIMER_ID)?.let {
                kitchen.requestedTimer.value = TimerTarget(it, intent.data)
            }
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
            val timerRequest = kitchen.requestedTimer.value
            LaunchedEffect(timerRequest, state.busy, state.placement, state.error) {
                val target = timerRequest ?: return@LaunchedEffect
                if (!state.busy && (state.placement != null || state.error) && kitchen.requestedTimer.value == target) {
                    kitchen.requestedTimer.value = null
                    state.session?.takeIf { !state.error && it.active(System.currentTimeMillis()) &&
                        target.matches(state.selected, it) }?.let { session ->
                        TimerAlerts.silence(application, target.address)
                        if (!session.showing) kitchen.session(session.copy(showing = true), state)
                    }
                }
            }
            SousChef(kitchen)
        }
    }
}

private enum class Page { Pantry, Recipes, Cook, Shopping, Community }

@Composable
internal fun kitchenColors() =
    if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFF88DFB5), inversePrimary = Color(0xFF006A47), onPrimary = Color(0xFF003923),
        primaryContainer = Color(0xFF15523D), onPrimaryContainer = Color(0xFFC2F5D9),
        secondaryContainer = Color(0xFF274C3E), onSecondaryContainer = Color(0xFFCEF3DF),
        background = Color(0xFF101613), surface = Color(0xFF19221D)
    ) else lightColorScheme(
        primary = Color(0xFF006A47), inversePrimary = Color(0xFF88DFB5), primaryContainer = Color(0xFFD8F3E3),
        onPrimaryContainer = Color(0xFF124630), secondaryContainer = Color(0xFFD8F3E3),
        onSecondaryContainer = Color(0xFF124630), background = Color(0xFFF7F8F2),
        surface = Color.White, onSurface = Color(0xFF1B3025)
    )

@Composable
fun SousChef(kitchen: Kitchen = viewModel()) {
    val colors = kitchenColors()
    val state by kitchen.state.collectAsStateWithLifecycle()
    val incoming = kitchen.incomingRecipes.firstOrNull()
    if (incoming != null && !state.busy && !state.error && state.placement != null) {
        val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
        LaunchedEffect(incoming, state.selected) {
            kitchen.acceptShare(incoming) { android.widget.Toast.makeText(app, it, android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    if (state.placement != null || state.error) key(state.selected) {
        CompositionLocalProvider(LocalPhotos provides if (state.placement == null) null else kitchen.photos) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val settings = remember(context) { PantrySettings(context, kitchen::refreshExpiry) }
            val saved = rememberSaveableStateHolder()
            val current = state.session?.takeIf { it.showing }
            val cooking = current?.let { session -> state.recipes.find { it.id == session.recipeId } }
            val companion = rememberServerCommunity(kitchen, state.selected)
            LifecycleResumeEffect(state.copies.isNotEmpty(), companion) {
                if (companion != null) kitchen.serverUpdates.check()
                if (state.copies.isNotEmpty()) kitchen.updates.check()
                kitchen.refreshTimers()
                onPauseOrDispose {}
            }
            MaterialTheme(colorScheme = colors) {
                UndoEvents(kitchen, state)
                kitchen.transferReview.value?.takeIf { it.destination.database == state.selected }?.let { review ->
                    BringKitchen(review, state, kitchen.joiningWithLocal, { kitchen.transferReview.value = null }) {
                        kitchen.transferKitchen(review)
                    }
                }
                state.householdNotice?.let { notice ->
                    AlertDialog(onDismissRequest = kitchen::dismissHouseholdNotice,
                        title = { Text("Household update") }, text = { Text(notice) },
                        confirmButton = { TextButton(kitchen::dismissHouseholdNotice) { Text("OK") } })
                }
            }
            // Full-screen destinations without a Scaffold must not inherit the
            // launch window's light background when the device is in dark mode.
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
                    if (!kitchen.setup.finished && !state.error) {
                        Welcome(settings, kitchen.setup::complete)
                    } else if (current != null && cooking != null) {
                        CookMode(current, cooking, state, kitchen)
                    } else {
                        // Opening a timer while editing must not discard a draft.
                        saved.SaveableStateProvider("kitchen") { KitchenScreens(kitchen, state, colors, settings) }
                    }
                }
            }
        }
    }
}

@Composable
private fun KitchenScreens(kitchen: Kitchen, state: KitchenState, colors: ColorScheme,
                           settings: PantrySettings) {
    var page by rememberSaveable { mutableStateOf(Page.Pantry) }
    var recipeId by rememberSaveable { mutableStateOf<String?>(null) }
    var assistant by rememberSaveable { mutableStateOf<KitchenFeature?>(null) }
    var assistantSearch by remember { mutableStateOf("") }
    fun closeAssistant() {
        assistant = null
        assistantSearch = ""
    }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var useItUp by rememberSaveable { mutableStateOf(false) }
    var planning by rememberSaveable { mutableStateOf(false) }
    var reviewingShareId by rememberSaveable { mutableStateOf<String?>(null) }
    var importing by rememberSaveable { mutableStateOf<RecipeInput?>(null) }
    var writing by rememberSaveable { mutableStateOf(false) }
    val tabs = rememberSaveableStateHolder()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var showCloudSync by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var initialSettingsPage by rememberSaveable { mutableStateOf("") }
    val layout = glanceLayout(page == Page.Pantry)
    var glance by rememberSaveable { mutableStateOf(false) }
    var soon by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<Place?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        onPauseOrDispose {}
    }
    val server by kitchen.serverStatus
    if (state.serverName != null) {
        LaunchedEffect(state.selected, state.busy, server.loaded) {
            if (!server.loaded && !state.busy) kitchen.server(ServerCommand.Restore)
        }
        if (server.automatic && server.importReview == null && !kitchen.mealEditorOpen.value && editing == null && !writing && !reviewing && assistant == null &&
            importing == null && state.sharedRecipe == null && state.session?.keep != true && !state.error) {
            ServerSyncLifecycle(state.selected, kitchen.autoSync)
        }
    }
    val shopping = page == Page.Shopping
    val visible = state.items.filter { it.shopping == shopping }
    val ready = !state.busy && !state.error
    MaterialTheme(colorScheme = colors) {
        server.importReview?.let { ServerImportDialog(it, ready && !server.syncing, kitchen::server) }
        val recipe = state.recipes.firstOrNull { it.id == recipeId }
        if (writing) {
            fun commit(before: Recipe?, result: Recipe) {
                kitchen.commitRecipe(state.selected, before, result) {
                    writing = false
                    recipeId = result.id
                }
            }
            RecipeEditor(recipe, state, {
                writing = false
                if (recipe == null) recipeId = null
            }, editingId = recipeId, saveCopy = { commit(null, it) }) { result ->
                if (recipeId == null || recipe != null) commit(recipe, result)
            }
            return@MaterialTheme
        }
        val ideas: () -> Unit = {
            closeAssistant()
            importing = RecipeInput.Ideas
        }
        val feature = assistant
        if (feature != null && state.placement != null) {
            KitchenAssistantScreen(state, today, kitchen::applyReview, ::closeAssistant, {
                closeAssistant()
                page = Page.Recipes
                recipeId = it.id
            }, idea = ideas, initial = feature, initialSearch = assistantSearch)
            return@MaterialTheme
        }
        val head = state.sharedRecipe
        val shared = head?.takeIf { importing == null && it.id == reviewingShareId }
        if ((importing != null || shared != null) && editing == null && !reviewing && !planning && state.placement != null) {
            key(state.selected, shared?.id) {
                RecipeImportView(shared, state, kitchen, importing ?: RecipeInput.Text, close = {
                    if (shared != null) kitchen.discardShare(state.selected, shared.id) else importing = null
                }, saved = {
                    importing = null
                    page = Page.Recipes
                    recipeId = it.id
                })
            }
            return@MaterialTheme
        }
        // Defer external navigation while a draft, purchase review, settings
        // or a kitchen exchange is open. A link never writes a kitchen row.
        LaunchedEffect(state.selected) {
            if (kitchen.linkedRecipe.value?.kitchen != state.selected) kitchen.linkedRecipe.value = null
        }
        val canNavigate = ready && state.placement != null && editing == null && !reviewing &&
            !showSettings && !showCloudSync && !kitchen.mealEditorOpen.value && !kitchen.publicationOpen.value &&
            server.importReview == null && kitchen.transferReview.value == null && kitchen.incomingRecipes.isEmpty()
        val route = kitchen.shareRoute.value
        val request = kitchen.navigation.value
        if (canNavigate && !planning && (head != null || route != null)) {
            LaunchedEffect(state.selected, head, route) {
                // A restored dialog registers its DisposableEffect during this composition.
                if (kitchen.mealEditorOpen.value || kitchen.publicationOpen.value) return@LaunchedEffect
                if (route != null) {
                    kitchen.shareRoute.value = null
                    if (route.kitchen != state.selected) return@LaunchedEffect
                    if (route.recipeId != null) {
                        page = Page.Recipes
                        recipeId = route.recipeId
                    } else if (head?.id == route.inputId) reviewingShareId = route.inputId
                } else if (head != null) {
                    if (head.link == null) reviewingShareId = head.id
                    else kitchen.routeShare(state.selected, head)
                }
            }
        } else if (canNavigate && request != null && head == null && route == null) {
            LaunchedEffect(request) {
                if (request != kitchen.navigation.value || kitchen.mealEditorOpen.value ||
                    kitchen.publicationOpen.value) return@LaunchedEffect
                kitchen.navigation.value = null
                if (request.kitchen != null && request.kitchen != state.selected) return@LaunchedEffect
                kitchen.linkedRecipe.value = request.takeIf { it.publication != null }
                val target = request.destination
                query = ""
                filter = null
                soon = target == KitchenLink.UseSoon
                useItUp = target == KitchenLink.UseItUp
                glance = false
                planning = target == KitchenLink.Plan && layout == CookLayout.Single
                recipeId = request.recipeId?.let { id -> state.recipes.find { it.id.equals(id, true) }?.id }
                page = when (target) {
                    KitchenLink.Pantry, KitchenLink.UseSoon -> Page.Pantry
                    KitchenLink.Shopping, KitchenLink.AddShopping, KitchenLink.Assistant -> Page.Shopping
                    KitchenLink.Community -> Page.Community
                    KitchenLink.Cook, KitchenLink.Cooking, KitchenLink.UseItUp, KitchenLink.Plan -> Page.Cook
                    KitchenLink.Recipes, KitchenLink.Recipe, KitchenLink.Import -> Page.Recipes
                }
                when (target) {
                    KitchenLink.Cooking -> state.session?.takeIf { it.active(System.currentTimeMillis()) }
                        ?.let { kitchen.session(it.copy(showing = true), state) }
                    KitchenLink.Assistant -> {
                        assistantSearch = request.search
                        assistant = request.feature ?: KitchenFeature.ADD_GROCERIES
                    }
                    KitchenLink.AddShopping -> editing = "new"
                    KitchenLink.Import -> importing = request.feature?.input ?: RecipeInput.Text
                    else -> Unit
                }
            }
        }
        val besideLibrary = (page == Page.Recipes || page == Page.Cook) && !planning && layout == CookLayout.Beside && !state.error
        if (recipe != null && !besideLibrary) {
            RecipeDetail(recipe, state, kitchen, { recipeId = null }, { writing = true })
            return@MaterialTheme
        }
        if (planning && state.placement != null) {
            tabs.SaveableStateProvider("planner") {
                CookPlanner(state, today, settings.days, kitchen, layout, useItUp, { useItUp = it }, full = true, plan = {},
                    close = { planning = false }, selected = null, back = {}, editRecipe = {}) { recipeId = it.id }
            }
            return@MaterialTheme
        }
        if (reviewing && shopping) {
            PurchaseReview(visible.filter { it.checked }, state, { reviewing = false }) { purchases ->
                kitchen.putAway(purchases) { reviewing = false }
            }
            return@MaterialTheme
        }
        editing?.let { id ->
            if (state.placement != null) {
                ReviewedFoodEditor(id, shopping, if (shopping) null else filter, state, today, kitchen,
                    dismiss = { editing = null }, bought = { editing = null; page = Page.Shopping }) { item ->
                    if (!shopping) { query = ""; soon = false; if (filter != null) filter = item.place }
                    editing = null
                }
                return@MaterialTheme
            }
        }
        if (showSettings) {
            KitchenSettings(kitchen, state, settings, initialSettingsPage) {
                showSettings = false
                initialSettingsPage = ""
            }
            return@MaterialTheme
        }
        val cloud = kitchen.currentHousehold?.takeIf {
            BuildConfig.CLOUD_TAB && CloudSite.current.accepts(it) && state.selected == it.database &&
                !state.offline && !state.checkoutPending
        }
        if (showCloudSync) {
            if (cloud != null && state.householdNotice == null) {
                CloudRefreshDialog(kitchen, state, cloud) { showCloudSync = false }
            } else LaunchedEffect(Unit) { showCloudSync = false }
        }
        if (!showCloudSync) InvitationReview(kitchen, state) {
            initialSettingsPage = "Household"
            showSettings = true
        }
        if (kitchen.setup.showHighlights && !state.error && state.session == null &&
            state.sharedRecipe == null && request == null && !state.syncing) {
            LaunchedEffect(kitchen.setup) { kitchen.setup.markSeen() }
            val offerHousehold = BuildConfig.CLOUD_TAB && !BuildConfig.DEBUG && state.selected == "local"
            WhatsNewScreen(BuildConfig.VERSION_NAME, kitchen.setup::hideHighlights,
                household = if (!offerHousehold) null else ({
                    kitchen.setup.hideHighlights()
                    initialSettingsPage = "Household"
                    showSettings = true
                }))
            return@MaterialTheme
        }
        val window = LocalWindowInfo.current.containerSize
        val density = LocalDensity.current
        val width = window.width / density.density
        val height = window.height / density.density
        val wide = width >= 700 && height >= 500
        val scale = density.fontScale.coerceAtLeast(1f)
        val iconTabs = if (wide) scale > 1.25f else width < 340 * scale
        val compact = width < 360 * scale || height < 500
        val canAdd = (page == Page.Pantry || page == Page.Recipes && recipe == null) && ready
        val addLabel = if (page == Page.Recipes) "Add recipe" else "Add food"
        val add: () -> Unit = { if (page == Page.Recipes) writing = true else editing = "new" }
        val count = state.items.count { it.shopping && !it.checked }
        // Material hides the icon semantics when a visible label is present.
        // Put the shopping count on the selectable tab in both layouts.
        fun tabSemantics(tab: Page) = if (tab == Page.Shopping && count > 0) {
            Modifier.semantics { stateDescription = "$count to buy" }
        } else Modifier
        val select = { tab: Page -> page = tab; query = ""; glance = false; recipeId = null }
        Row(Modifier.fillMaxSize()) {
            if (wide) NavigationRail(modifier = Modifier.width(if (iconTabs) 80.dp else 112.dp)) {
                Page.entries.forEach { tab ->
                    NavigationRailItem(page == tab, { select(tab) }, { TabIcon(tab, count, iconTabs) },
                        modifier = tabSemantics(tab), label = if (iconTabs) null else ({ Text(tab.name) }))
                }
            }
            Scaffold(modifier = if (shopping) Modifier.imePadding() else Modifier,
                snackbarHost = { UndoBar(kitchen, state) },
                bottomBar = {
                    Column {
                        ResumeBar(state, kitchen)
                        if (!wide) NavigationBar(containerColor = colors.surface) {
                            Page.entries.forEach { tab ->
                                NavigationBarItem(page == tab, { select(tab) }, { TabIcon(tab, count, iconTabs) },
                                    modifier = tabSemantics(tab), label = if (iconTabs) null else ({
                                        Text(tab.name, style = MaterialTheme.typography.labelSmall)
                                    }))
                            }
                        }
                    }
                }
            ) { padding ->
                val canPull = (cloud != null || state.serverName != null && server.host != null) &&
                    page in setOf(Page.Pantry, Page.Recipes, Page.Shopping)
                val syncing = if (cloud != null) state.syncing else server.syncing
                KitchenRefresh(canPull, syncing, Modifier.fillMaxSize().padding(padding), refresh = {
                    if (cloud != null) {
                        if (ready) showCloudSync = true
                    } else if (ready && !server.syncing) {
                        if (server.automatic && state.session?.keep != true) kitchen.autoSync.now(state.selected)
                        else kitchen.server(ServerCommand.Refresh)
                    }
                }) {
                    Row(Modifier.fillMaxWidth().padding(top = if (compact) 4.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.sous_chef), if (compact) "Sous Chef" else null, Modifier.size(32.dp))
                        if (!compact) Text("Sous Chef", Modifier.padding(start = 9.dp).weight(1f),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val statusWidth = if (compact) Modifier.weight(1f).padding(start = 8.dp)
                            else Modifier.widthIn(max = 124.dp * scale)
                        if (state.checkoutPending && !server.syncing && !state.syncing) {
                            TextButton({
                                initialSettingsPage = "Sync and Storage"
                                showSettings = true
                            }, statusWidth) { Text("Review purchase", style = MaterialTheme.typography.labelMedium) }
                        } else if (cloud != null) {
                            val label = when {
                                state.syncing -> "Syncing…"
                                state.awaitingReceipt -> "Verify sync"
                                state.pending > 0 -> "${state.pending} pending"
                                else -> state.kitchenLabel
                            }
                            TextButton({ showCloudSync = true }, statusWidth.semantics {
                                contentDescription = "Household sync"
                                stateDescription = label
                            }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                                Text(label, Modifier.padding(start = 4.dp), maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium)
                            }
                        } else Text(when {
                            state.selected == "local" -> "On this device"
                            state.syncing || state.serverName != null && server.syncing -> "Syncing…"
                            state.serverName != null && server.needsAttention -> "Check server sync"
                            state.pending > 0 -> state.kitchenLabel + " · " + state.pending + " pending"
                            else -> state.kitchenLabel
                        }, modifier = statusWidth, maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = colors.primary, style = MaterialTheme.typography.labelMedium)
                        if (canAdd && compact) FilledIconButton(add) { Icon(Icons.Default.Add, addLabel) }
                        IconButton({ assistant = KitchenFeature.ADD_GROCERIES }, enabled = ready) {
                            Icon(painterResource(R.drawable.assistant), "Kitchen assistant")
                        }
                        IconButton({ showSettings = true }) { Icon(Icons.Default.Settings, "Settings") }
                    }
                    if (shopping && !state.error) {
                        tabs.SaveableStateProvider("shopping") {
                            ShoppingScreen(state, kitchen, today, { reviewing = true }, { editing = it }, { assistant = KitchenFeature.ADD_GROCERIES })
                        }
                        return@KitchenRefresh
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PageTitle(page.name, Modifier.weight(1f).padding(vertical = if (compact) 6.dp else 12.dp))
                        if (page == Page.Pantry) IconButton({ editing = "scan" }, enabled = ready) {
                            Icon(painterResource(R.drawable.barcode), "Scan barcode")
                        }
                        if ((page == Page.Pantry || page == Page.Recipes) && layout == CookLayout.Single) {
                            IconButton({ glance = true }, enabled = !state.error && state.placement != null) {
                                Icon(painterResource(R.drawable.glance), "At a glance")
                            }
                        }
                        if (page == Page.Cook) {
                            if (compact) IconButton(ideas, enabled = ready) {
                                Icon(painterResource(R.drawable.suggest), "Suggest a recipe")
                            } else OutlinedButton(ideas, enabled = ready) { Text("Suggest a recipe") }
                        }
                        if (page == Page.Recipes && recipe == null) {
                            val startImport = { importing = RecipeInput.Text }
                            if (compact || width < 384 * scale) IconButton(startImport, enabled = ready) {
                                Icon(painterResource(R.drawable.recipe_import), "Import recipe")
                            } else OutlinedButton(startImport, enabled = ready) { Text("Import recipe") }
                        }
                        if (canAdd && !compact) FilledIconButton(add) { Icon(Icons.Default.Add, addLabel) }
                    }
                    if (state.error) {
                        Text("Couldn’t access your kitchen. Check device storage and try again.")
                        TextButton(onClick = { kitchen.reload() }) { Text("Reload kitchen") }
                    } else if (page == Page.Community) {
                        tabs.SaveableStateProvider("community") {
                            CommunityScreen(state, kitchen) { recipeId = it }
                        }
                    } else if (page == Page.Cook) {
                        tabs.SaveableStateProvider("cook") {
                            CookPlanner(state, today, settings.days, kitchen, layout, useItUp, { useItUp = it }, full = false,
                                plan = { planning = true }, close = {}, selected = recipe, back = { recipeId = null },
                                editRecipe = { writing = true }) { recipeId = it.id }
                        }
                    } else if (page == Page.Recipes) {
                        tabs.SaveableStateProvider("recipes") {
                            RecipeLibrary(state, kitchen, layout, glance, { glance = false }, today, settings.days,
                                recipe, { recipeId = null }, { writing = true }, { importing = it }) { recipeId = it.id }
                        }
                    } else {
                        GlancePanes(layout, glance, { glance = false }, insights = {
                            PantryInsights(state, today, settings.days, layout, { glance = false }, filter, soon,
                                filter = { place, useSoon ->
                                    filter = place
                                    soon = useSoon
                                    glance = false
                                }, edit = {
                                    glance = false
                                    editing = it.id
                                })
                        }) {
                            key(page) {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(bottom = 24.dp)) {
                                    if (visible.isNotEmpty()) item {
                                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                                            placeholder = { Text(if (largeText()) "Find food" else "Search your pantry") }, singleLine = true,
                                            leadingIcon = { Icon(Icons.Default.Search, null) },
                                            shape = RoundedCornerShape(18.dp))
                                        PantryControls(visible, today, state.outcomes.tally(today), settings,
                                            filter, soon, layout != CookLayout.Single) { place, useSoon ->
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
                                        if (!noMatches) OutlinedButton({ editing = "scan" }, enabled = ready) {
                                            Icon(painterResource(R.drawable.barcode), null)
                                            Text("Scan a barcode", Modifier.padding(start = 8.dp))
                                        }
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
                                            PantryRow(state.selected, item, today, ready, kitchen) { editing = item.id }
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
}

@Composable
internal fun ServerSyncLifecycle(key: String, scheduler: ServerAutoSync) {
    LifecycleResumeEffect(key, scheduler) {
        scheduler.resume(key)
        onPauseOrDispose { scheduler.pause(key) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KitchenRefresh(enabled: Boolean, syncing: Boolean, modifier: Modifier,
                           refresh: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val column = @Composable { Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), content = content) }
    if (enabled) PullToRefreshBox(isRefreshing = syncing, onRefresh = refresh, modifier = modifier) { column() }
    else Box(modifier) { column() }
}

@Composable
private fun TabIcon(tab: Page, count: Int, iconOnly: Boolean) {
    val label = tab.name.takeIf { iconOnly }
    if (tab == Page.Shopping) {
        BadgedBox(badge = {
            if (count > 0) {
                if (largeText()) Badge()
                else Badge { Text(if (count > 99) "99+" else count.toString(),
                    modifier = Modifier.clearAndSetSemantics {}) }
            }
        }) {
            Icon(Icons.Default.ShoppingCart, label)
        }
    } else {
        Icon(painterResource(when (tab) {
            Page.Pantry -> R.drawable.pantry
            Page.Recipes -> R.drawable.recipes
            Page.Cook -> R.drawable.cook
            else -> R.drawable.community
        }), label)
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PantryRow(scope: String, item: Food, today: LocalDate, ready: Boolean, kitchen: Kitchen, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    var askedVersion by rememberSaveable(item.id) { mutableStateOf<String?>(null) }
    fun askOutcome() { askedVersion = item.foodVersion(scope) }
    val step = if (normalizeName(item.unit) in setOf("g", "ml")) "50" else "1"
    fun use() {
        val next = item.adjust(false)
        if (next.out && item.past(today)) askOutcome() else kitchen.adjustStock(scope, item, next)
    }
    fun remove() {
        if (item.past(today)) askOutcome() else kitchen.delete(item, scope)
    }
    if (askedVersion != null && askedVersion == item.foodVersion(scope)) OutcomePrompt(item.name, { askedVersion = null }) { wasted ->
        askedVersion = null
        kitchen.adjustStock(scope, item, item.copy(quantity = java.math.BigDecimal.ZERO), wasted)
    }
    SwipeActions(ready, ::remove, if (item.out) "Add $step ${item.unit}" else "Use $step ${item.unit}",
        { if (item.out) kitchen.adjustStock(scope, item, item.adjust(true)) else use() }) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            val large = largeText()
            Row(Modifier.combinedClickable(enabled = ready, onClickLabel = "Edit food", onClick = edit,
                onLongClickLabel = "Adjust ${item.name}", onLongClick = { menu = true })
                .semantics {
                    if (ready) customActions = buildList {
                        if (!item.out) add(CustomAccessibilityAction("Use $step ${item.unit}") { use(); true })
                        add(CustomAccessibilityAction("Add $step ${item.unit}") { kitchen.adjustStock(scope, item, item.adjust(true)); true })
                        add(CustomAccessibilityAction("Copy to shopping list") { kitchen.copyToList(scope, item); true })
                        add(CustomAccessibilityAction("Delete") { remove(); true })
                    }
                }.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = if (large) Alignment.Top else Alignment.CenterVertically) {
                if (item.photo != null) {
                    KitchenPhoto(item.photo, 200, Modifier.padding(end = 10.dp).size(if (large) 36.dp else 48.dp))
                } else if (!large) {
                    Surface(Modifier.padding(end = 10.dp).size(36.dp), shape = androidx.compose.foundation.shape.CircleShape,
                        color = if (item.out) colors.surfaceVariant else colors.primaryContainer) {
                        Icon(painterResource(item.place.symbol), null, Modifier.padding(8.dp),
                            tint = if (item.out) colors.onSurfaceVariant else colors.primary)
                    }
                }
                TrailingDetailRow(Modifier.weight(1f), leading = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                }, trailing = {
                    Text(if (item.out) "Out" else item.amount, color = colors.primary, fontWeight = FontWeight.SemiBold)
                })
                StockActions(scope, item, today, ready, kitchen, step, menu, { menu = it }, ::use, ::remove)
            }
        }
    }
}
