package com.georgevina.souschef

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private fun LocalDate.label() = format(DateTimeFormatter.ofPattern("EEE, MMM d"))

@Composable
internal fun MealEditor(recipe: Recipe?, day: LocalDate, meal: PlannedMeal?, state: KitchenState,
                        kitchen: Kitchen, dismiss: () -> Unit, saved: (LocalDate) -> Unit) {
    val context = LocalContext.current
    var date by rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    var slot by rememberSaveable { mutableStateOf(meal?.slot ?: MealSlot.Dinner) }
    var note by rememberSaveable { mutableStateOf(meal?.note.orEmpty()) }
    var servings by rememberSaveable { mutableStateOf((meal?.servings ?: recipe?.servings)?.toString().orEmpty()) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val selected = LocalDate.ofEpochDay(date)
    val invalid = servings.isNotBlank() && (servings.toIntOrNull() ?: 0) < 1
    AlertDialog(onDismissRequest = dismiss, title = { Text(recipe?.title ?: "Recipe unavailable") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({
                DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d).toEpochDay() },
                    selected.year, selected.monthValue - 1, selected.dayOfMonth).show()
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
                isError = invalid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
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
internal fun WeekPlanner(state: KitchenState, today: LocalDate, kitchen: Kitchen, close: () -> Unit, open: (Recipe) -> Unit) {
    val scroll = rememberLazyListState()
    var first by rememberSaveable { mutableLongStateOf(MealPlanner.start(today).toEpochDay()) }
    val start = LocalDate.ofEpochDay(first)
    LaunchedEffect(first) { scroll.scrollToItem(0) }
    var adding by rememberSaveable { mutableStateOf<Long?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    val recipes = remember(state.recipes) { state.recipes.associateBy { it.id } }
    val needs = remember(start, state.recipes, state.items, state.meals) { kitchen.week(start, state) }
    val gap = remember(needs, state.items) { MealPlanner.gap(needs.missing, state.items, requireNotNull(state.placement)) }
    fun cancel() { adding = null; chosen = null; editing = null }
    fun saved(day: LocalDate) { first = MealPlanner.start(day).toEpochDay(); cancel() }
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
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Cook") }
                Text("Meal plan", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                TextButton({ first = MealPlanner.start(today).toEpochDay() }) { Text("Today") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ first -= 7 }) { Text("Previous") }
                Text(start.format(DateTimeFormatter.ofPattern("MMM d")) + " – " +
                    start.plusDays(6).format(DateTimeFormatter.ofPattern("MMM d, yyyy")))
                TextButton({ first += 7 }) { Text("Next") }
            }
            if (state.error) Text("Couldn’t update the plan. Try again.", color = MaterialTheme.colorScheme.error)
            key(first) {
                LazyColumn(Modifier.weight(1f), state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
                    if (needs.count > 0) item {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SectionTitle("This week’s groceries")
                                if (needs.missing.isEmpty() && needs.checks.isEmpty()) Text("Your pantry covers this week.")
                                needs.missing.forEach { Text(it.copy(note = "").line()) }
                                needs.checks.distinct().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                                if (gap.changes.isNotEmpty()) {
                                    if (gap.covered > 0) Text("${gap.covered} already on your list")
                                    Button({ kitchen.shopWeek(start) }, enabled = !state.busy) { Text("Add week to shopping") }
                                } else if (gap.needs > 0) Text("Everything for the week is on your list")
                            }
                        }
                    }
                    for (offset in 0L..6L) {
                        val day = start.plusDays(offset)
                        item(key = day.toString()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text((if (day == today) "Today · " else "") + day.label(),
                                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                IconButton({ adding = day.toEpochDay() }) { Icon(Icons.Default.Add, "Add meal for ${day.label()}") }
                            }
                            HorizontalDivider()
                        }
                        items(state.meals.filter { it.day == day }, key = { it.id }) { meal ->
                            val recipe = recipes[meal.recipeId]
                            PlannedMealRow(meal, recipe, state, kitchen, { cook(meal) },
                                { editing = meal.id }, open)
                        }
                    }
                }
            }
            UndoBar(kitchen, state)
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
    adding?.let { epoch ->
        val day = LocalDate.ofEpochDay(epoch)
        val recipe = recipes[chosen]
        if (recipe != null) MealEditor(recipe, day, null, state, kitchen, ::cancel, ::saved)
        else {
            var query by rememberSaveable { mutableStateOf("") }
            AlertDialog(onDismissRequest = ::cancel, title = { Text("Plan ${day.label()}") }, text = {
                Column {
                    OutlinedTextField(query, { query = it }, label = { Text("Find a recipe") }, singleLine = true)
                    if (recipes.isEmpty()) Text("Save a recipe in Recipes first.")
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(state.recipes.filter { it.matches(query) }, key = { it.id }) {
                            TextButton({ chosen = it.id }) { Text(it.title) }
                        }
                    }
                }
            }, confirmButton = { TextButton(::cancel) { Text("Cancel") } })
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
                    KitchenPhoto(recipe?.photo, 200, Modifier.padding(end = 12.dp).size(56.dp))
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
