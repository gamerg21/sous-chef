package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.launch

internal enum class CookLayout { Single, Beside, Stacked }

internal fun cookLayout(width: Float, horizontalFold: Boolean) = when {
    width >= 700f -> CookLayout.Beside
    width >= 600f && horizontalFold -> CookLayout.Stacked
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
                kitchen.session(session.copy(gathered = if (checked) session.gathered + line.id else session.gathered - line.id))
            }
        }
    }
}

@Composable
private fun FinishPage(session: CookSession, plan: CookingPlan, busy: Boolean, kitchen: Kitchen) {
    val added = session.added
    if (added != null) {
        SectionTitle("Your pantry is updated.")
        if (added > 0) Text("Updated $added shopping " + if (added == 1) "item." else "items.")
        if (session.timers.isNotEmpty()) Text("Your timers will stop when you finish cooking.")
        return
    }
    SectionTitle("Pantry changes")
    if (plan.deductions.isEmpty()) Text("Nothing to deduct.")
    for ((food, left) in plan.deductions) {
        Text("${food.name} · ${food.amount} → ${Units.amount(left, food.unit)}")
        food.expires?.let { Text("Use by $it", style = MaterialTheme.typography.bodySmall) }
    }
    plan.checks.forEach { Text(it) }
    if (plan.missing.isNotEmpty()) {
        SectionTitle("Missing")
        plan.missing.forEach { Text(it.line()) }
        CheckRow(session.addMissing, "Add missing items to shopping", !busy) {
            kitchen.session(session.copy(addMissing = it))
        }
    }
    TextButton({ kitchen.session(null) }, enabled = !busy) { Text("Finish without updating") }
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
            key(recipe.id, layout, recipe.steps.size) {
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
    val ready = !state.busy && !pager.isScrollInProgress && session.page == page
    LaunchedEffect(page, state.busy) {
        if (!state.busy && !state.error && session.page != page) kitchen.session(session.copy(page = page))
    }
    fun close() {
        if (!state.busy) kitchen.session(session.copy(page = page, showing = false))
    }
    BackHandler { close() }
    if (ending) ConfirmRemoval(if (session.timers.isEmpty()) "End cooking without updating the pantry?"
        else "End cooking and stop all timers without updating the pantry?", "End cooking", { ending = false }) {
        ending = false
        kitchen.session(null)
    }
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(::close, enabled = !state.busy) { Text("Close") }
            Text(recipe.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, fontFamily = FontFamily.Serif)
            if (session.added == null) TextButton({ ending = true }, enabled = !state.busy) { Text("End cooking") }
        }
        LinearProgressIndicator(progress = { (page + 1f) / (last + 1) }, modifier = Modifier.fillMaxWidth())
        if (state.error) Text("Couldn’t update the kitchen. Close and reload before retrying.",
            color = MaterialTheme.colorScheme.error)
    }
    val pages: @Composable ColumnScope.() -> Unit = {
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = !state.busy,
            verticalAlignment = Alignment.Top, pageSpacing = 16.dp) { index ->
            val number = first + index
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(session.copy(page = number).place(recipe.steps.size),
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                when (number) {
                    0 -> Gather(recipe, session, null, !ready, kitchen)
                    last -> FinishPage(session, plan, !ready, kitchen)
                    else -> {
                        val step = recipe.steps[number - 1]
                        Text(step.text, style = MaterialTheme.typography.headlineMedium)
                        StepTimers(session, number, step.text, kitchen, !ready)
                        if (side && number < recipe.steps.size) {
                            SectionTitle("Up next")
                            Text(recipe.steps[number].text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    val controls: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton({ scope.launch { pager.animateScrollToPage(pager.settledPage - 1) } },
                enabled = ready && page > first) { Text("Back") }
            when {
                page < last -> Button({ scope.launch { pager.animateScrollToPage(pager.settledPage + 1) } },
                    enabled = ready) { Text("Next") }
                session.added != null -> Button({ kitchen.session(null) }, enabled = ready) { Text("Finish") }
                else -> Button({ kitchen.applyPlan(recipe, session.scale, plan, true, session.addMissing) {} },
                    enabled = ready) { Text("Update my pantry") }
            }
        }
    }
    val frame = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 8.dp)
    val gap = Arrangement.spacedBy(12.dp)
    if (side) {
        Row(frame, horizontalArrangement = Arrangement.spacedBy(hinge + 32.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                header()
                TimerStrip(session, kitchen, !ready)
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
                    else TimerStrip(session, kitchen, !ready, board = true)
                }
                controls()
            }
        }
    } else {
        Column(frame, verticalArrangement = gap) {
            header()
            TimerStrip(session, kitchen, !ready)
            pages()
            controls()
        }
    }
}
