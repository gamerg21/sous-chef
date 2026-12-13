package com.georgevina.souschef

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import android.widget.Toast
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun LocalDate.label() = format(DateTimeFormatter.ofPattern("EEE, MMM d"))

@Composable
internal fun MealEditor(recipe: Recipe?, day: LocalDate, meal: PlannedMeal?, state: KitchenState,
                        kitchen: Kitchen, dismiss: () -> Unit, saved: (LocalDate) -> Unit) {
    DisposableEffect(kitchen) {
        kitchen.mealEditorOpen.value = true
        onDispose { kitchen.mealEditorOpen.value = false }
    }
    val context = LocalContext.current
    var date by rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    var slot by rememberSaveable { mutableStateOf(meal?.slot ?: MealSlot.Dinner) }
    var note by rememberSaveable { mutableStateOf(meal?.note.orEmpty()) }
    var servings by rememberSaveable { mutableStateOf(if (meal == null) (recipe?.servings ?: 2).toString() else meal.servings?.toString().orEmpty()) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val selected = LocalDate.ofEpochDay(date)
    val limit = if (meal == null) 48 else maxOf(100, meal.servings ?: 0)
    val invalid = (meal == null || servings.isNotBlank()) && (servings.toIntOrNull() ?: 0) !in 1..limit
    AlertDialog(onDismissRequest = dismiss, title = { Text(recipe?.title ?: "Recipe unavailable") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({
                DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d).toEpochDay() },
                    selected.year, selected.monthValue - 1, selected.dayOfMonth).apply {
                    if (meal == null) datePicker.minDate = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault())
                        .toInstant().toEpochMilli()
                }.show()
            }) { Text(selected.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy"))) }
            Column {
                MealSlot.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { choice ->
                            FilterChip(slot == choice, { slot = choice }, { Text(choice.name) })
                        }
                    }
                }
            }
            OutlinedTextField(servings, { servings = it }, label = { Text("Servings") }, singleLine = true,
                isError = invalid, supportingText = if (invalid) ({ Text("Enter 1 to $limit servings") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(note, { note = it }, label = { Text("Meal notes") })
            if (meal != null) {
                TextButton({
                    val cooked = if (meal.cookedAt == null) System.currentTimeMillis() else null
                    kitchen.saveMeal(meal.copy(cookedAt = cooked), dismiss)
                }, enabled = !state.busy) {
                    Text(if (meal.cookedAt == null) "Mark cooked without using stock" else "Mark uncooked")
                }
                TextButton({ confirm = true }) { Text("Remove meal", color = MaterialTheme.colorScheme.error) }
            }
            if (state.error) Text("Changes couldn’t be saved. Try again.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(onClick = {
            val row = meal ?: PlannedMeal(requireNotNull(recipe).id, selected)
            kitchen.saveMeal(row.copy(day = selected, slot = slot, servings = servings.toIntOrNull(),
                note = note.trim())) { saved(selected) }
        }, enabled = !invalid && !state.busy && recipe != null) { Text(if (meal == null) "Add meal" else "Save") }
    }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
    if (confirm && meal != null) ConfirmRemoval("Remove this meal from the plan?", "Remove", { confirm = false }) {
        kitchen.removeMeal(meal, dismiss)
    }
}

@Composable
internal fun CookPlanner(state: KitchenState, today: LocalDate, days: Int, kitchen: Kitchen,
                         layout: CookLayout, useItUp: Boolean, setUseItUp: (Boolean) -> Unit,
                         full: Boolean, plan: () -> Unit, close: () -> Unit,
                         selected: Recipe?, back: () -> Unit, editRecipe: () -> Unit, open: (Recipe) -> Unit) {
    val context = LocalContext.current
    var first by rememberSaveable { mutableLongStateOf(MealPlanner.start(today).toEpochDay()) }
    val start = LocalDate.ofEpochDay(first)
    var grid by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf<Long?>(null) }
    var slot by rememberSaveable { mutableStateOf(MealSlot.Dinner) }
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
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
                val verb = if (source is PlanSource.Meal) "Moved" else "Added"
                Toast.makeText(context, "$verb to ${meal.slot.name} · ${meal.day.label()}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    fun shop() = kitchen.shopWeek(start)
    fun cook(meal: PlannedMeal) {
        val recipe = recipes[meal.recipeId] ?: return
        val current = state.session
        val scale = meal.scale(recipe)
        when {
            current != null && current.recipeId == recipe.id && (current.mealId == null || current.mealId == meal.id) ->
                kitchen.session(current.copy(showing = true, mealId = meal.id, scale = scale))
            current?.keep == true && replacing == null -> replacing = meal.id
            else -> kitchen.session(CookSession(recipe.id, scale, mealId = meal.id))
        }
    }
    val drag = remember(first, layout, grid, state.selected) { PlanDrag() }
    val scroll = key(first) { rememberScrollState() }
    @Composable fun navigation() = PlanNavigation(week, today) { first = it.toEpochDay() }
    @Composable fun timeline() = WeekTimeline(week, state, kitchen, today, drag, scroll, ::shop, ::pick, ::manage, open)
    if (full) {
        BackHandler(onBack = close)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Cook") }
                    Text("Meal plan", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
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
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 32.dp)) {
                            if (week.open > 0) item { WeekSummary(week, false, state.busy, ::shop) }
                            for (day in week.days) {
                                item(key = day.toString()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text((if (day == today) "Today · " else "") + day.label(),
                                            Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                        IconButton({ pick(PlanTarget(day, MealSlot.Dinner)) }) {
                                            Icon(Icons.Default.Add, "Add meal for ${day.label()}")
                                        }
                                    }
                                    HorizontalDivider()
                                }
                                items(state.meals.filter { it.day == day }, key = { it.id }) { meal ->
                                    PlannedMealRow(meal, recipes[meal.recipeId], state, kitchen, { cook(meal) },
                                        { editing = meal.id }, open)
                                }
                            }
                        }
                    }
                }
                UndoBar(kitchen, state)
            }
        }
    } else if (layout == CookLayout.Single) {
        CookList(state, today, days, useItUp, setUseItUp, plan, null, ::cook, open)
    } else {
        PlanDragArea(drag, scroll, state, ::hold, ::drop) {
            GlancePanes(layout, false, {}, insights = {
                Column { navigation(); timeline() }
            }, main = {
                if (selected == null) CookList(state, today, days, useItUp, setUseItUp, null, drag, ::cook, open)
                else key(selected.id) { RecipeDetail(selected, state, kitchen, back, editRecipe, embedded = true) }
            })
        }
    }
    state.meals.find { it.id == replacing }?.let { row ->
        ConfirmRemoval("End your current cook and start this meal?", "Start over", { replacing = null }) {
            cook(row)
            replacing = null
        }
    }
    state.meals.find { it.id == editing }?.let { meal ->
        MealEditor(recipes[meal.recipeId], meal.day, meal, state, kitchen, ::cancel, ::saved)
    }
    recipes[chosen]?.let { MealEditor(it, today, null, state, kitchen, ::cancel, ::saved) }
    adding?.let { epoch ->
        val day = LocalDate.ofEpochDay(epoch)
        PlanRecipePicker(day, slot, { slot = it }, state, ::cancel) {
            drop(PlanSource.Recipe(it.id), PlanTarget(day, slot))
        }
    }
    state.meals.find { it.id == managing }?.let { current ->
        val target = PlanTarget(current.day, current.slot)
        PlanDialog("${current.slot.name} · ${current.day.label()}", "Done", ::cancel) {
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(week.slots[target].orEmpty(), key = { it.id }) { meal ->
                    PlannedMealRow(meal, recipes[meal.recipeId], state, kitchen,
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
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Find a recipe") }, singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MealSlot.entries.forEach { choice ->
                FilterChip(slot == choice, { select(choice) }, { Text(choice.name) })
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        if (recipe.favorited) Text("★", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PlannedMealRow(meal: PlannedMeal, recipe: Recipe?, state: KitchenState, kitchen: Kitchen,
                           cook: () -> Unit, edit: () -> Unit, open: (Recipe) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val canCook = recipe != null && meal.cookedAt == null
    val readiness = remember(recipe, meal.servings, canCook, state.items) {
        if (recipe != null && canCook && recipe.ingredients.isNotEmpty())
            kitchen.preview(recipe, meal.scale(recipe), state.items).label else null
    }
    fun remove() = kitchen.removeMeal(meal) {}
    fun update(next: PlannedMeal) {
        menu = false
        kitchen.saveMeal(next)
    }
    SwipeActions(!state.busy, ::remove, if (canCook) "Cook" else null, cook) {
        Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.combinedClickable(enabled = !state.busy, onLongClickLabel = "Meal actions",
                onLongClick = { menu = true }, onClick = { if (recipe != null) open(recipe) else edit() })
                .padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (recipe != null) RecipeImage(recipe, Modifier.padding(end = 12.dp).size(56.dp), 200)
                    Column(Modifier.weight(1f)) {
                        Text(listOfNotNull(meal.slot.name, meal.servings?.let { "Serves $it" },
                            if (meal.cookedAt != null) "Cooked" else null).joinToString(" · "),
                            color = MaterialTheme.colorScheme.primary)
                        Text(recipe?.title ?: "Recipe unavailable", style = MaterialTheme.typography.titleLarge)
                        if (readiness != null) Text(readiness, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (meal.note.isNotEmpty()) Text(meal.note)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (canCook) Button(cook, enabled = !state.busy) { Text("Cook meal") }
                    if (recipe != null) TextButton({ open(recipe) }) { Text("View recipe") }
                    TextButton(edit) { Text("Edit meal") }
                }
            }
            DropdownMenu(menu, { menu = false }) {
                if (canCook) DropdownMenuItem({ Text("Cook") }, { menu = false; cook() })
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
