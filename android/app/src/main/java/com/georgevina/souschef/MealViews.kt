package com.georgevina.souschef

import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.platform.LocalDensity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import android.widget.Toast
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun LocalDate.label() = format(DateTimeFormatter.ofPattern("EEE, MMM d"))

private val mealSaver = listSaver<PlannedMeal, String>(
    save = { listOf(it.recipeId, it.day.toString(), it.slot.name, it.servings?.toString().orEmpty(),
        it.note, it.cookedAt?.toString().orEmpty(), it.id, it.createdAt.toString(), it.updatedAt.toString()) },
    restore = { PlannedMeal(it[0], LocalDate.parse(it[1]), MealSlot.valueOf(it[2]), it[3].toIntOrNull(),
        it[4], it[5].toLongOrNull(), it[6], it[7].toLong(), it[8].toLong()) }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MealEditor(recipe: Recipe?, day: LocalDate, meal: PlannedMeal?, state: KitchenState,
                        kitchen: Kitchen, dismiss: () -> Unit, saved: (LocalDate) -> Unit) {
    DisposableEffect(kitchen) {
        kitchen.mealEditorOpen.value = true
        onDispose { kitchen.mealEditorOpen.value = false }
    }
    val scope = rememberSaveable { state.selected }
    val before = meal?.let { rememberSaveable(saver = mealSaver) { it } }
    val adding = before == null
    val recipeWasMissing = rememberSaveable { !adding && recipe == null }
    var date by rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var slot by rememberSaveable { mutableStateOf(before?.slot ?: MealSlot.Dinner) }
    var note by rememberSaveable { mutableStateOf(before?.note.orEmpty()) }
    var servings by rememberSaveable {
        mutableStateOf(if (adding) (recipe?.servings ?: 2).coerceIn(1, 48).toString()
            else before?.servings?.toString().orEmpty())
    }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PlannedMeal?>(null) }
    val selected = LocalDate.ofEpochDay(date)
    val limit = if (adding) 48 else maxOf(100, before?.servings ?: 0)
    val invalid = (adding || servings.isNotBlank()) && (servings.toIntOrNull() ?: 0) !in 1..limit
    val earliest = if (adding) LocalDate.now() else null
    val past = earliest != null && selected < earliest
    val available = if (recipe == null) recipeWasMissing && before != null
        else before == null || before.recipeId == recipe.id
    val ready = !invalid && !past && !state.busy && available && scope == state.selected
    val dirty = before != null && (before.day != selected || before.slot != slot ||
        before.servings != servings.toIntOrNull() || before.note != note)

    fun commit(draft: PlannedMeal, decision: MealDecision? = null) {
        kitchen.commitMeal(scope, before, draft, decision, recipeWasMissing,
            conflict = { pending = draft }) { saved(it.day) }
    }
    fun submit(toggleCooked: Boolean = false) {
        if (!ready) return
        val row = before ?: PlannedMeal(requireNotNull(recipe).id, selected)
        val cooked = if (!toggleCooked) row.cookedAt else if (row.cookedAt == null) System.currentTimeMillis() else null
        commit(row.copy(day = selected, slot = slot, servings = servings.toIntOrNull(),
            note = if (note == row.note) note else note.trim(), cookedAt = cooked))
    }

    val density = LocalDensity.current
    Dialog(onDismissRequest = { if (!state.busy) dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides density) {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(recipe?.title ?: "Recipe unavailable", style = MaterialTheme.typography.titleLarge)
                            OutlinedButton({ calendar = true }, enabled = !state.busy) {
                                Text(selected.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")))
                            }
                            if (past) Text("Choose today or a later date.", color = MaterialTheme.colorScheme.error)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MealSlot.entries.forEach { choice ->
                                    FilterChip(slot == choice, { slot = choice }, { Text(choice.name) })
                                }
                            }
                            NumberStepper("Servings", servings, 1, limit, minimum = 1, invalid = invalid) { servings = it }
                            if (invalid) Text("Enter 1 to $limit servings", color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Meal notes") })
                            if (before != null) {
                                if (meal != before) Text("This meal changed. Save to combine edits or review conflicts.")
                                if (before.cookedAt == meal.cookedAt) {
                                    TextButton({ submit(toggleCooked = true) }, enabled = ready) {
                                        val action = if (before.cookedAt == null) "Mark cooked without using stock" else "Mark uncooked"
                                        Text(if (dirty) "Save and " + action.replaceFirstChar { it.lowercase() } else action)
                                    }
                                }
                                if (meal == before) TextButton({ confirm = true }, enabled = !state.busy) {
                                    Text("Remove meal", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            if (state.error) Text("Changes couldn’t be saved. Try again.", color = MaterialTheme.colorScheme.error)
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(dismiss, enabled = !state.busy) { Text("Cancel") }
                            Button({ submit() }, enabled = ready) { Text(if (adding) "Add meal" else "Save") }
                        }
                    }
                }
            }
        }
    }
    if (calendar) KitchenCalendar(selected, earliest, { calendar = false }) {
        calendar = false
        date = it.toEpochDay()
    }
    if (confirm && before != null) ConfirmRemoval("Remove this meal from the plan?", "Remove", { confirm = false }) {
        confirm = false
        kitchen.removeMeal(scope, before, dismiss)
    }
    val draft = pending
    if (draft != null && before != null) {
        val fields = FieldReview()
        before.mergeEdits(meal, draft, fields)
        EditConflictDialog(fields.conflicts, state.busy, { pending = null }) { keepMine ->
            pending = null
            commit(draft, MealDecision(meal, keepMine))
        }
    }
}

@Composable
internal fun CookPlanner(state: KitchenState, now: java.time.LocalDateTime, days: Int, kitchen: Kitchen,
                         layout: CookLayout, useItUp: Boolean, setUseItUp: (Boolean) -> Unit,
                         full: Boolean, plan: () -> Unit, close: () -> Unit,
                         selected: Recipe?, back: () -> Unit, editRecipe: () -> Unit, open: (Recipe) -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val today = now.toLocalDate()
    var first by rememberSaveable { mutableLongStateOf(MealPlanner.start(today).toEpochDay()) }
    val start = LocalDate.ofEpochDay(first)
    var grid by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf<Long?>(null) }
    var slot by rememberSaveable { mutableStateOf(MealSlot.Dinner) }
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val week = remember(start, state.recipes, state.items, state.meals, state.placement) {
        val needs = kitchen.week(start, state)
        PlanWeek(start, needs, MealPlanner.gap(needs.missing, state.items, requireNotNull(state.placement)), state)
    }
    val recipes = week.recipes
    fun cancel() { adding = null; chosen = null; editing = null; managing = null }
    fun saved(day: LocalDate) { first = MealPlanner.start(day).toEpochDay(); cancel() }
    fun pick(target: PlanTarget) {
        managing = null
        slot = target.slot
        adding = target.day.toEpochDay()
    }
    fun manage(target: PlanTarget) { managing = week.slots[target]?.firstOrNull()?.id }
    fun hold(source: PlanSource) {
        when (source) {
            is PlanSource.Recipe -> chosen = source.id
            is PlanSource.Meal -> managing = source.id
        }
    }
    fun drop(source: PlanSource, target: PlanTarget) {
        kitchen.dropPlan(source, target, state.selected) { meal ->
            cancel()
            if (meal != null) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val verb = if (source is PlanSource.Meal) "Moved" else "Added"
                Toast.makeText(context, "$verb to ${meal.slot.name} · ${meal.day.label()}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val shop = weekShoppingAction(kitchen, state.selected, start)
    val startCook = cookStarter(state, kitchen)
    fun cook(meal: PlannedMeal) {
        val recipe = recipes[meal.recipeId] ?: return
        startCook(recipe, meal.scale(recipe), meal)
    }
    val drag = remember(first, layout, grid, state.selected) { PlanDrag() }
    val scroll = key(first) { rememberScrollState() }
    @Composable fun navigation() = PlanNavigation(week, today) { first = it.toEpochDay() }
    @Composable fun timeline() = WeekTimeline(week, state, kitchen, today, drag, scroll, shop, ::pick, ::manage, open)
    if (full) {
        BackHandler(onBack = close)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Cook") }
                    PageTitle("Meal plan", Modifier.weight(1f))
                    TextButton({ grid = !grid }) { Text(if (grid) "List" else "Grid") }
                }
                navigation()
                if (state.error) Text("Couldn’t update the plan. Try again.", color = MaterialTheme.colorScheme.error)
                Box(Modifier.weight(1f)) {
                    if (grid) PlanDragArea(drag, scroll, state, ::hold, ::drop) {
                        Column {
                            val choices = remember(state.recipes) { state.recipes.plannerChoices("") }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(choices, key = { it.id }) { recipe ->
                                    val source = PlanSource.Recipe(recipe.id)
                                    AssistChip({ hold(source) }, enabled = !state.busy, label = {
                                        Text(recipe.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }, modifier = Modifier.widthIn(max = 220.dp).planSource(drag, source)
                                        .testTag("planRecipe-${recipe.id}"))
                                }
                            }
                            timeline()
                        }
                    } else key(first) {
                        val agenda = rememberLazyListState()
                        val swipes = rememberRowSwipes(agenda, state.selected, week, state.busy, state.session, editing, adding)
                        LazyColumn(state = agenda, verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 32.dp)) {
                            item { WeekSummary(week, false, state.busy, shop) }
                            for (day in week.days) {
                                val meals = state.meals.filter { it.day == day }
                                item(key = day.toString()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(day.label(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold)
                                        if (day == today) Surface(shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.primaryContainer) {
                                            Text("Today", Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                                items(meals, key = { it.id }) { meal ->
                                    PlannedMealRow(meal, recipes[meal.recipeId], state, kitchen, swipes, { cook(meal) },
                                        { editing = meal.id }, open)
                                }
                                item(key = "add-$day") {
                                    TextButton({ pick(PlanTarget(day, MealSlot.Dinner)) }, enabled = !state.busy,
                                        modifier = Modifier.semantics { contentDescription = "Add meal for ${day.label()}" }) {
                                        Icon(Icons.Default.Add, null)
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (meals.isEmpty()) "Plan a meal" else "Add another meal")
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
                UndoBar(kitchen, state)
            }
        }
    } else if (layout == CookLayout.Single) {
        CookList(state, kitchen, now, days, useItUp, setUseItUp, plan, null, ::cook, open)
    } else {
        PlanDragArea(drag, scroll, state, ::hold, ::drop) {
            GlancePanes(layout, false, {}, insights = {
                Column { navigation(); timeline() }
            }, main = {
                if (selected == null) CookList(state, kitchen, now, days, useItUp, setUseItUp, null, drag, ::cook, open)
                else key(selected.id) { RecipeDetail(selected, state, kitchen, back, editRecipe, embedded = true) }
            })
        }
    }
    val edited = state.meals.find { it.id == editing }
    val picked = recipes[chosen]
    if ((editing != null && edited == null) || (chosen != null && picked == null)) {
        if (state.householdNotice != null) LaunchedEffect(Unit) { cancel() }
        else AlertDialog(onDismissRequest = ::cancel, title = { Text("Plan changed") },
            text = { Text("This meal or recipe was removed. Your changes were not saved.") },
            confirmButton = { TextButton(::cancel) { Text("Close") } })
    }
    edited?.let { meal ->
        MealEditor(recipes[meal.recipeId], meal.day, meal, state, kitchen, ::cancel, ::saved)
    }
    picked?.let { MealEditor(it, today, null, state, kitchen, ::cancel, ::saved) }
    adding?.let { epoch ->
        val day = LocalDate.ofEpochDay(epoch)
        PlanRecipePicker(day, slot, { slot = it }, state, ::cancel) {
            drop(PlanSource.Recipe(it.id), PlanTarget(day, slot))
        }
    }
    state.meals.find { it.id == managing }?.let { current ->
        val target = PlanTarget(current.day, current.slot)
        PlanDialog("${current.slot.name} · ${current.day.label()}", "Done", ::cancel) {
            val list = rememberLazyListState()
            val swipes = rememberRowSwipes(list, state.selected, week, state.busy, state.session, target)
            LazyColumn(Modifier.weight(1f, fill = false), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(week.slots[target].orEmpty(), key = { it.id }) { meal ->
                    PlannedMealRow(meal, recipes[meal.recipeId], state, kitchen, swipes,
                        { cancel(); cook(meal) }, { cancel(); editing = meal.id }, { cancel(); open(it) })
                }
            }
            TextButton({ pick(target) }) { Text("Add another meal") }
        }
    }
}

// Give the lazy list stable bounds as results, focus and the keyboard change.
@Composable
private fun PlanDialog(title: String, close: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 540.dp).fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(dismiss) { Text(close) }
                    }
                    content()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanRecipePicker(day: LocalDate, slot: MealSlot, select: (MealSlot) -> Unit, state: KitchenState,
                             dismiss: () -> Unit, add: (Recipe) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val choices = remember(state.recipes, query) { state.recipes.plannerChoices(query) }
    PlanDialog("Plan ${day.label()}", "Cancel", dismiss) {
        // Keep the results reachable when the keyboard or large text
        // leaves less room than the search field and meal choices need.
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text("Find a recipe") }, singleLine = true)
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MealSlot.entries.forEach { choice ->
                        FilterChip(slot == choice, { select(choice) }, { Text(choice.name) })
                    }
                }
            }
            if (choices.isEmpty()) item {
                Text(if (state.recipes.isEmpty()) "Save a recipe in Recipes first." else "No recipes found.")
            }
            items(choices, key = { it.id }) { recipe ->
                Surface(onClick = { add(recipe) }, enabled = !state.busy, shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RecipeThumbnail(recipe)
                        Column(Modifier.weight(1f)) {
                            Text(recipe.title, style = MaterialTheme.typography.titleSmall)
                            recipe.servings?.let { Text("Serves $it", style = MaterialTheme.typography.bodySmall) }
                        }
                        if (recipe.favorited) Text("★", Modifier.semantics { contentDescription = "Favorite" },
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PlannedMealRow(meal: PlannedMeal, recipe: Recipe?, state: KitchenState, kitchen: Kitchen,
                           swipes: RowSwipes, cook: () -> Unit, edit: () -> Unit, open: (Recipe) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val canCook = recipe != null && meal.cookedAt == null
    val readiness = remember(recipe, meal.servings, canCook, state.items) {
        if (recipe != null && canCook && recipe.ingredients.isNotEmpty())
            kitchen.preview(recipe, meal.scale(recipe), state.items).label else null
    }
    fun remove() = kitchen.removeMeal(state.selected, meal) {}
    fun update(next: PlannedMeal) {
        menu = false
        kitchen.commitMeal(state.selected, meal, next, recipeWasMissing = recipe == null)
    }
    val enabled = recipe != null && state.canStartCook(recipe, meal)
    val title = recipe?.title ?: "Recipe unavailable"
    val shape = RoundedCornerShape(18.dp)
    val detail = listOfNotNull(meal.slot.name, meal.servings?.let { "Serves $it" },
        if (meal.cookedAt != null) "Cooked" else null).joinToString(" · ")
    SwipeActions(swipes, meal.id, title, !state.busy, shape = shape,
        trailing = listOf(removeAction(title, ::remove, "Remove")),
        leading = if (enabled) listOf(cookAction(title, cook)) else emptyList(),
        summaryContent = { showIcon -> SwipeRecipeSummary(recipe, title, detail, showIcon, meal.note) }) {
        Surface(shape = shape, modifier = Modifier.fillMaxWidth().testTag("agenda-${meal.id}")) {
            Column(Modifier.combinedClickable(enabled = !state.busy, onLongClickLabel = "Meal actions",
                onLongClick = { menu = true }, onClick = { if (recipe != null) open(recipe) else edit() })
                .padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (recipe != null) RecipeImage(recipe, Modifier.padding(end = 12.dp).size(56.dp)
                        .alpha(if (meal.cookedAt == null) 1f else .5f), 200)
                    Column(Modifier.weight(1f)) {
                        Text(detail, color = MaterialTheme.colorScheme.primary)
                        Text(title, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (meal.cookedAt == null) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (readiness != null) Text("Pantry · $readiness", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (meal.note.isNotEmpty()) Text(meal.note)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (canCook) Button(cook, enabled = enabled) { Text("Cook meal") }
                    if (recipe != null) TextButton({ open(recipe) }) { Text("View recipe") }
                    TextButton(edit) { Text("Edit meal") }
                }
            }
            DropdownMenu(menu, { menu = false }) {
                if (canCook) DropdownMenuItem({ Text("Cook") }, { menu = false; cook() }, enabled = enabled)
                DropdownMenuItem({ Text(if (meal.cookedAt == null) "Mark cooked" else "Mark uncooked") }, {
                    update(meal.copy(cookedAt = if (meal.cookedAt == null) System.currentTimeMillis() else null))
                })
                for (slot in MealSlot.entries) if (slot != meal.slot) {
                    DropdownMenuItem({ Text("Move to ${slot.name}") }, { update(meal.copy(slot = slot)) })
                }
                meal.servings?.let { n ->
                    DropdownMenuItem({ Text("More servings") }, { update(meal.copy(servings = n + 1)) }, enabled = n < 100)
                    DropdownMenuItem({ Text("Fewer servings") }, { update(meal.copy(servings = n - 1)) }, enabled = n > 1)
                }
                HorizontalDivider()
                DropdownMenuItem({ Text("Remove", color = MaterialTheme.colorScheme.error) }, { menu = false; remove() })
            }
        }
    }
}
