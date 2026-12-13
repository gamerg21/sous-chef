package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.launch

internal enum class CookLayout { Single, Beside, Stacked }

internal fun cookLayout(width: Float, horizontalFold: Boolean) = when {
    width >= 600f && horizontalFold -> CookLayout.Stacked
    width >= 700f -> CookLayout.Beside
    else -> CookLayout.Single
}

private val nonLetters = Regex("[^\\p{L}]+")
private fun nouns(text: String) = text.lowercase().split(nonLetters).filter(String::isNotEmpty).map { word ->
    when {
        word.endsWith("oes") || word.endsWith("ches") || word.endsWith("shes") -> word.dropLast(2)
        word.endsWith("ies") && word.length > 4 -> word.dropLast(3) + "y"
        word.endsWith("s") && !word.endsWith("ss") && word.length > 3 -> word.dropLast(1)
        else -> word
    }
}

internal fun RecipeStep.mentions(ingredient: Ingredient) =
    nouns(ingredient.name).lastOrNull()?.let { it in nouns(text) } == true

@Composable
internal fun separatingFold(): FoldingFeature? {
    val activity = LocalActivity.current ?: return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val fold by produceState<FoldingFeature?>(null, activity, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { info ->
                value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull {
                    it.isSeparating || it.state == FoldingFeature.State.HALF_OPENED
                }
            }
        }
    }
    return fold
}

@Composable
private fun Gather(recipe: Recipe, session: CookSession, step: RecipeStep?, busy: Boolean, kitchen: Kitchen) {
    val left = recipe.ingredients.count { it.id !in session.gathered }
    SectionTitle(when {
        recipe.ingredients.isEmpty() -> "No ingredients listed"
        left == 0 -> "Ready to cook"
        left == recipe.ingredients.size -> "Gather $left " + if (left == 1) "ingredient" else "ingredients"
        else -> "$left more to gather"
    })
    recipe.ingredients.forEach { line ->
        val highlighted = remember(step, line.name) { step?.mentions(line) == true }
        Surface(shape = MaterialTheme.shapes.medium,
            color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
            CheckRow(line.id in session.gathered, line.line(session.scale), !busy) { checked ->
                kitchen.progress(session, session.copy(gathered = if (checked) session.gathered + line.id else session.gathered - line.id))
            }
        }
    }
}

@Composable
private fun ReviewGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun FinishPage(session: CookSession, plan: CookingPlan, busy: Boolean, kitchen: Kitchen,
                       state: KitchenState, mealChanged: Boolean) {
    if (state.serverName != null) {
        val status by kitchen.serverStatus
        if (status.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.needsAttention && (session.added == null || state.serverCook != ServerCookState.None)) status.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        when (state.serverCook) {
            ServerCookState.Unconfirmed -> {
                SectionTitle("Check the server before continuing")
                Text("The server may already have updated the pantry. Check the result to avoid deducting twice.")
                return
            }
            ServerCookState.Refreshing -> {
                SectionTitle("Saved on the server")
                Text("Refresh to download the updated stock. This won’t cook the recipe again.")
                return
            }
            ServerCookState.None -> Unit
        }
    }
    if (session.added == null && mealChanged) {
        SectionTitle("The planned meal changed")
        val cooked = state.meals.any { it.id == session.mealId && it.cookedAt != null }
        Text(if (cooked) "This meal is already marked cooked. Finishing here won’t deduct any more ingredients."
            else "This meal changed or was removed. Finish without updating the pantry, then review the plan.")
        if (session.timers.isNotEmpty()) Text("Your timers will stop when you finish cooking.")
        return
    }
    val added = session.added
    if (added == null) state.cookReview(session).meal?.let { meal ->
        Text("${meal.day.label()} · ${meal.slot}", fontWeight = FontWeight.SemiBold)
        if (meal.note.isNotBlank()) Text(meal.note)
    }
    Text("Enjoy your meal", Modifier.semantics { heading() }, fontFamily = FontFamily.Serif,
        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    if (added != null) {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.primaryContainer) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.CheckCircle, null)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (session.serverToken != null) "Your shared pantry is updated." else "Your pantry is updated.",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (added > 0) Text("Updated $added shopping " + if (added == 1) "item." else "items.")
                }
            }
        }
        if (session.timers.isNotEmpty()) Text("Your timers will stop when you finish cooking.")
        return
    }
    if (state.serverName != null) Text("This preview uses the stock on your phone. Cooking on the server uses the latest shared amounts.")
    if (plan.deductions.isEmpty()) Text("Nothing to deduct.")
    else ReviewGroup("This will use") {
        plan.deductions.forEachIndexed { index, deduction ->
            val food = deduction.item
            if (index > 0) HorizontalDivider()
            TrailingDetailRow(leading = {
                Column {
                    Text(food.name, fontWeight = FontWeight.SemiBold)
                    Text("${food.amount} → ${Units.amount(deduction.remaining, food.unit)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    food.expires?.let { Text("Use by $it", style = MaterialTheme.typography.bodySmall) }
                }
            }, trailing = {
                Text("−${Units.amount(deduction.quantity, food.unit)}", fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            })
        }
    }
    if (plan.missing.isNotEmpty() || state.serverName != null) {
        ReviewGroup(if (plan.missing.isNotEmpty()) "You didn’t have" else "Shopping list") {
            plan.missing.forEach { Text(it.line()) }
            Row(Modifier.fillMaxWidth().toggleable(session.addMissing, !busy, Role.Switch) {
                kitchen.session(session.copy(addMissing = it), state)
            }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Add missing items to shopping", Modifier.weight(1f))
                Switch(session.addMissing, onCheckedChange = null, enabled = !busy)
            }
        }
    }
    if (plan.checks.isNotEmpty()) ReviewGroup("Check by hand") {
        plan.checks.forEach { Text(it) }
    }
    TextButton({ kitchen.session(null, state) }, enabled = !busy) { Text("Finish without updating") }
}

@Composable
internal fun CookMode(session: CookSession, recipe: Recipe, state: KitchenState, kitchen: Kitchen) {
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    val fold = separatingFold()
    val density = LocalDensity.current
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
            val layout = cookLayout(maxWidth.value, horizontal)
            val hinge = with(density) {
                when {
                    fold == null -> 0.dp
                    horizontal -> fold.bounds.height().toDp()
                    else -> fold.bounds.width().toDp()
                }
            }
            key(recipe.id, session.mealId, layout, recipe.steps.map { it.id }) {
                CookPages(session, recipe, state, kitchen, layout, hinge)
            }
        }
    }
}

@Composable
internal fun CookPages(session: CookSession, recipe: Recipe, state: KitchenState, kitchen: Kitchen,
                      layout: CookLayout, hinge: androidx.compose.ui.unit.Dp) {
    val side = layout == CookLayout.Beside
    val stacked = layout == CookLayout.Stacked
    val first = if (side || stacked) 1 else 0
    val last = recipe.steps.size + 1
    val pager = rememberPagerState(initialPage = session.page.coerceIn(first, last) - first) { last - first + 1 }
    val page = pager.settledPage + first
    val scope = rememberCoroutineScope()
    val plan = remember(recipe, state.items, session.scale) { kitchen.preview(recipe, session.scale, state.items) }
    var ending by rememberSaveable { mutableStateOf(false) }
    var choosing by remember(recipe.id, session.mealId) { mutableStateOf(false) }
    val clock = timerClock(session.timers, kitchen)
    val haptic = LocalHapticFeedback.current
    var timerCount by remember { mutableIntStateOf(session.timers.size) }
    var committed by remember { mutableStateOf(session.added != null) }
    LaunchedEffect(session.timers.size, session.added) {
        if (session.timers.size > timerCount || (!committed && session.added != null))
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        timerCount = session.timers.size
        committed = session.added != null
    }
    val pending = state.serverCook != ServerCookState.None
    val mealChanged = session.mealId != null && state.meals.none {
        it.id == session.mealId && it.recipeId == recipe.id && it.cookedAt == null && it.scale(recipe) == session.scale
    }
    val ready = !state.busy && !pager.isScrollInProgress && session.page == page
    LaunchedEffect(page, state.busy, state.householdNotice) {
        if (state.busy || state.error || session.page == page) return@LaunchedEffect
        // A conflict can restore a newer step with the same recipe and meal.
        // Move the pager to it before allowing another progress write.
        if (state.householdNotice != null) pager.scrollToPage(session.page.coerceIn(first, last) - first)
        else kitchen.session(session.copy(page = page), state)
    }
    fun cookLocally() {
        choosing = false
        kitchen.applyPlan(state.selected, recipe, session.scale, plan, state.cookReview(session)) {}
    }
    if (choosing && state.serverName != null && !pending && !mealChanged) {
        AlertDialog(onDismissRequest = { choosing = false },
            title = { Text("Update ${state.serverName}?") },
            text = { Text("Offline edits, photos and deletions may reach the server in batches. Cooking deducts shared stock only in the final batch. Updating offline uses this preview and syncs later.") },
            confirmButton = {
                TextButton({
                    choosing = false
                    kitchen.server(ServerCommand.Cook(recipe, session, plan))
                }, enabled = ready && !kitchen.serverStatus.value.syncing) { Text("Cook on server") }
            },
            dismissButton = {
                TextButton(::cookLocally, enabled = ready) { Text("Update offline") }
                TextButton({ choosing = false }) { Text("Cancel") }
            })
    }
    fun close() {
        if (!state.busy) kitchen.session(session.copy(page = page, showing = false), state)
    }
    BackHandler { close() }
    if (ending) ConfirmRemoval(if (session.timers.isEmpty()) "End cooking without updating the pantry?"
        else "End cooking and stop all timers without updating the pantry?", "End cooking", { ending = false }) {
        ending = false
        kitchen.session(null, state)
    }
    // At accessibility sizes put the title in the scrolling page, so a
    // long name cannot push the instructions and timer controls off screen.
    val expandedText = largeText()
    val pageHeading = expandedText && layout == CookLayout.Single
    val arrows = !expandedText && page < last
    val place = session.copy(page = page).place(recipe.steps.size)
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(::close, enabled = !state.busy) { Icon(Icons.Default.Close, "Close") }
            if (pageHeading) Text(place,
                Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            else Text(recipe.title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            RecipeChatButton(recipe, state.selected, compact = true)
            if (session.added == null && !pending) Box {
                var menu by remember { mutableStateOf(false) }
                IconButton({ menu = true }, enabled = !state.busy) { Icon(Icons.Default.MoreVert, "Cooking options") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("End cooking", color = MaterialTheme.colorScheme.error) },
                        { menu = false; ending = true }, enabled = !state.busy)
                }
            }
        }
        if (state.error) Text("Couldn’t update the kitchen. Close and reload before retrying.",
            color = MaterialTheme.colorScheme.error)
    }
    val pages: @Composable ColumnScope.() -> Unit = {
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = !state.busy,
            verticalAlignment = Alignment.Top, pageSpacing = 16.dp) { index ->
            val number = first + index
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (pageHeading) Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Serif)
                else if (!expandedText && number < last) {
                    // The fixed counter below already announces the current step.
                    Text(session.copy(page = number).place(recipe.steps.size).uppercase(),
                        Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.5.sp,
                        fontWeight = FontWeight.Bold)
                } else Text(session.copy(page = number).place(recipe.steps.size),
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                when (number) {
                    0 -> Gather(recipe, session, null, !ready, kitchen)
                    last -> FinishPage(session, plan, !ready, kitchen, state, mealChanged)
                    else -> {
                        val step = recipe.steps[number - 1]
                        Text(step.text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
                        StepTimers(session, number, step.text, kitchen, !ready, clock)
                        if ((side || stacked) && number < recipe.steps.size) {
                            SectionTitle("Up next")
                            Text(recipe.steps[number].text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                // Keep timer permissions reachable without letting the notice
                // consume the step viewport at large text sizes.
                if (layout == CookLayout.Single && number < last && session.timers.any { it.ends > System.currentTimeMillis() })
                    AlertOptions(kitchen)
            }
        }
    }
    val controls: @Composable () -> Unit = {
        val checking = page == last && pending
        val label = when {
            page < last -> "Next"
            checking -> if (state.serverCook == ServerCookState.Refreshing) "Refresh pantry" else "Check result"
            session.added != null || mealChanged -> "Finish"
            else -> "Update my pantry"
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton({ scope.launch { pager.animateScrollToPage(pager.settledPage - 1) } },
                modifier = Modifier.size(if (expandedText) 48.dp else 72.dp, 52.dp),
                enabled = ready && page > first) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back") }
            if (arrows) {
                Text(place, Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                FilledIconButton({ scope.launch { pager.animateScrollToPage(pager.settledPage + 1) } },
                    modifier = Modifier.size(72.dp, 52.dp), enabled = ready) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next")
                }
            } else Button(onClick = {
                when {
                    page < last -> scope.launch { pager.animateScrollToPage(pager.settledPage + 1) }
                    checking -> kitchen.server(ServerCommand.CheckCook)
                    session.added != null || mealChanged -> kitchen.session(null, state)
                    state.serverName == null -> cookLocally()
                    else -> choosing = true
                }
            }, enabled = ready && (!checking || !kitchen.serverStatus.value.syncing),
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
    }
    val frame = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 8.dp)
    val gap = Arrangement.spacedBy(12.dp)
    if (side) {
        Row(frame, horizontalArrangement = Arrangement.spacedBy(hinge + 32.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                header()
                TimerStrip(session, kitchen, !ready, clock)
                Gather(recipe, session, recipe.steps.getOrNull(page - 1), !ready, kitchen)
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) {
                pages()
                controls()
            }
        }
    } else if (stacked) {
        Column(frame, verticalArrangement = Arrangement.spacedBy(hinge + 28.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                header()
                pages()
            }
            Column(Modifier.weight(1f), verticalArrangement = gap) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                    if (session.timers.isEmpty()) Gather(recipe, session, null, !ready, kitchen)
                    else TimerStrip(session, kitchen, !ready, clock, board = true)
                }
                controls()
            }
        }
    } else {
        Column(frame, verticalArrangement = gap) {
            header()
            TimerStrip(session, kitchen, !ready, clock, showOptions = false)
            pages()
            controls()
        }
    }
}
