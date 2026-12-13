package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private val recipeSaver = Saver<Recipe, String>({ RecipeCodec.encode(it) }, RecipeCodec::decode)

@Composable
private fun Field(label: String, text: String, modifier: Modifier = Modifier.fillMaxWidth(),
                  type: KeyboardType = KeyboardType.Text, multiline: Boolean = false,
                  invalid: Boolean = false, update: (String) -> Unit) {
    OutlinedTextField(text, update, modifier, label = { Text(label) }, isError = invalid,
        singleLine = !multiline, keyboardOptions = KeyboardOptions(keyboardType = type))
}

private fun String.positiveInt() = trim().toIntOrNull()?.takeIf { it > 0 }
private fun String.nutrient() = Units.parse(this)?.toDouble()?.takeIf { it.isFinite() }
private fun String.invalidInt() = isNotBlank() && positiveInt() == null
private fun String.invalidNutrition() = isNotBlank() && nutrient() == null
private fun Double?.editable() = this?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty()

@Composable
internal fun RecipeEditor(original: Recipe?, state: KitchenState, close: () -> Unit, importHint: String? = null, save: (Recipe) -> Unit) {
    val initial = if (importHint != null) requireNotNull(original) else rememberSaveable(saver = recipeSaver) { original ?: Recipe() }
    var draft by rememberSaveable(stateSaver = recipeSaver) { mutableStateOf(initial) }
    var servings by rememberSaveable { mutableStateOf(initial.servings?.toString().orEmpty()) }
    var minutes by rememberSaveable { mutableStateOf(initial.totalTimeMinutes?.toString().orEmpty()) }
    var tags by rememberSaveable { mutableStateOf("") }
    var kcal by rememberSaveable { mutableStateOf(initial.caloriesKcal.editable()) }
    var protein by rememberSaveable { mutableStateOf(initial.proteinGrams.editable()) }
    var carbs by rememberSaveable { mutableStateOf(initial.carbsGrams.editable()) }
    var fat by rememberSaveable { mutableStateOf(initial.fatGrams.editable()) }
    var ingredient by rememberSaveable { mutableStateOf("") }
    var step by rememberSaveable { mutableStateOf("") }
    val pantry = remember(state.items) {
        state.items.filterNot { it.shopping }.map { it.name }.distinctBy(::normalizeName).sortedBy { it.lowercase() }
    }
    var reordering by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val focus = LocalFocusManager.current
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val additions = remember(ingredient, pantry) {
        ingredient.lines().filter(String::isNotBlank).map { line ->
            val parsed = IngredientParser.parse(line)
            pantry.find { normalizeName(it) == normalizeName(parsed.name) }?.let { parsed.copy(name = it) } ?: parsed
        }
    }
    val instructions = remember(step) {
        step.lines().map(String::trim).filter(String::isNotBlank).map { RecipeStep(it) }
    }
    val changedElsewhere = importHint == null && original != null && original != initial
    val valid = !changedElsewhere && draft.title.isNotBlank() && draft.steps.none { it.text.isBlank() } && !servings.invalidInt() && !minutes.invalidInt() &&
        listOf(kcal, protein, carbs, fat).none { it.invalidNutrition() } && additions.none { it.name.isBlank() }
    fun result() = draft.copy(
        servings = servings.positiveInt(), totalTimeMinutes = minutes.positiveInt(),
        tags = draft.tags.withNewTags(tags),
        caloriesKcal = kcal.nutrient(), proteinGrams = protein.nutrient(), carbsGrams = carbs.nutrient(), fatGrams = fat.nutrient(),
        ingredients = draft.ingredients + additions, steps = draft.steps + instructions
    )
    fun leave() {
        if (state.busy) return
        if (importHint != null || result() != initial || servings.invalidInt() || minutes.invalidInt() ||
            listOf(kcal, protein, carbs, fat).any { it.invalidNutrition() }) discard = true else close()
    }
    BackHandler { if (reordering != null) reordering = null else leave() }
    val heading = when {
        importHint != null -> "Review recipe"
        original == null -> "New recipe"
        else -> "Edit recipe"
    }
    fun order(section: String?) {
        focus.clearFocus()
        reordering = section
    }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
            val compact = maxWidth < 330.dp * LocalDensity.current.fontScale
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = ::leave) { Text("Cancel") }
                    if (!compact) Text(heading, style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { save(result()) }, enabled = valid && !loading && !state.busy) { Text("Save") }
                }
                if (changedElsewhere) Text("This recipe changed while you were editing. Reopen it to use the latest version.",
                    color = MaterialTheme.colorScheme.error)
                else if (state.error) Text("Couldn’t save. Check your storage and retry.", color = MaterialTheme.colorScheme.error)
                Column(Modifier.onGloballyPositioned { viewport = it.boundsInRoot() }.verticalScroll(scroll)
                    .padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (compact) SectionTitle(heading)
                    if (!importHint.isNullOrBlank()) {
                        SectionTitle("Check before saving")
                        Text(importHint, color = MaterialTheme.colorScheme.primary)
                    }
                    Field("Recipe title", draft.title, multiline = true) { draft = draft.copy(title = it) }
                    PhotoEditor(draft.photo, loading || state.busy, { loading = it }) { draft = draft.copy(photo = it) }
                    Field("Description", draft.summary, multiline = true) { draft = draft.copy(summary = it) }
                    NumberStepper("Servings", servings, 1, 48) { servings = it }
                    NumberStepper("Minutes", minutes, 5, 1440) { minutes = it }

                    OrderTitle("Ingredients", draft.ingredients.size, reordering, ::order)
                    if (reordering == "Ingredients") {
                        RecipeOrder("ingredient", draft.ingredients, scroll, { viewport }, { it.line() }) {
                            draft = draft.copy(ingredients = it)
                        }
                    } else {
                        draft.ingredients.forEachIndexed { i, line ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(onClick = { editing = line.id }, modifier = Modifier.weight(1f)) {
                                    val link = line.mappingLabel.takeIf { it.isNotBlank() }?.let { "\nPantry · $it" }.orEmpty()
                                    Text(line.line() + link, Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.primary)
                                }
                                if (reordering == null) IconButton({
                                    draft = draft.copy(ingredients = draft.ingredients.toMutableList().apply { removeAt(i) })
                                }) { Icon(Icons.Default.Close, "Remove ingredient ${i + 1}") }
                            }
                        }
                        Field("One ingredient per line", ingredient, multiline = true) { ingredient = it }
                        Text("Try 1½ cups flour. Tap an ingredient to link it to a pantry item.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(enabled = additions.isNotEmpty() && additions.none { it.name.isBlank() }, onClick = {
                            draft = draft.copy(ingredients = draft.ingredients + additions)
                            ingredient = ""
                        }) { Text("Add ingredient") }
                    }

                    OrderTitle("Steps", draft.steps.size, reordering, ::order)
                    if (reordering == "Steps") {
                        RecipeOrder("step", draft.steps, scroll, { viewport }, RecipeStep::text) {
                            draft = draft.copy(steps = it)
                        }
                    } else {
                        draft.steps.forEachIndexed { i, row ->
                            key(row.id) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Field("Step ${i + 1}", row.text, Modifier.weight(1f), multiline = true, invalid = row.text.isBlank()) { text ->
                                        draft = draft.copy(steps = draft.steps.toMutableList().apply { this[i] = row.copy(text = text) })
                                    }
                                    if (reordering == null) IconButton({
                                        draft = draft.copy(steps = draft.steps.toMutableList().apply { removeAt(i) })
                                    }) { Icon(Icons.Default.Close, "Remove step ${i + 1}") }
                                }
                            }
                        }
                        Field("One step per line", step, multiline = true) { step = it }
                        TextButton(enabled = instructions.isNotEmpty(), onClick = {
                            draft = draft.copy(steps = draft.steps + instructions)
                            step = ""
                        }) { Text("Add step") }
                    }

                    SectionTitle("Tags")
                    if (draft.tags.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            draft.tags.forEachIndexed { i, tag ->
                                InputChip(selected = true, onClick = {
                                    draft = draft.copy(tags = draft.tags.toMutableList().apply { removeAt(i) })
                                }, label = { Text(tag) }, trailingIcon = { Icon(Icons.Default.Close, "Remove tag $tag") })
                            }
                        }
                    }
                    fun addTags() {
                        draft = draft.copy(tags = draft.tags.withNewTags(tags))
                        tags = ""
                    }
                    OutlinedTextField(tags, { tags = it }, Modifier.fillMaxWidth(), label = { Text("Add tag") },
                        singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addTags() }),
                        trailingIcon = { IconButton(::addTags, enabled = tags.isNotBlank()) { Icon(Icons.Default.Add, "Add tags") } })

                    SectionTitle("Nutrition per serving")
                    Text("Leave blank to use an estimate when available.", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = if (compact) 1 else 2) {
                        Field("Calories", kcal, Modifier.weight(1f), KeyboardType.Decimal, invalid = kcal.invalidNutrition()) { kcal = it }
                        Field("Protein (g)", protein, Modifier.weight(1f), KeyboardType.Decimal, invalid = protein.invalidNutrition()) { protein = it }
                        Field("Carbs (g)", carbs, Modifier.weight(1f), KeyboardType.Decimal, invalid = carbs.invalidNutrition()) { carbs = it }
                        Field("Fat (g)", fat, Modifier.weight(1f), KeyboardType.Decimal, invalid = fat.invalidNutrition()) { fat = it }
                    }
                    Field("Source URL", draft.sourceURL, type = KeyboardType.Uri) { draft = draft.copy(sourceURL = it) }
                    Field("Notes", draft.notes, multiline = true) { draft = draft.copy(notes = it) }
                }
            }
        }
    }
    if (discard) {
        val existing = original != null && importHint == null
        AlertDialog(onDismissRequest = { discard = false },
            title = { Text(if (existing) "Discard your changes?" else "Discard this recipe?") },
            confirmButton = {
                TextButton(close) { Text(if (existing) "Discard changes" else "Discard recipe", color = MaterialTheme.colorScheme.error) }
            }, dismissButton = { TextButton({ discard = false }) { Text("Keep editing") } })
    }
    draft.ingredients.find { it.id == editing }?.let { row ->
        IngredientDialog(row, pantry, { editing = null }) { edited ->
            draft = draft.copy(ingredients = draft.ingredients.map { if (it.id == row.id) edited else it })
            editing = null
        }
    }
}

// A tag received from iOS can itself contain commas. Parse only newly typed text.
internal fun List<String>.withNewTags(input: String): List<String> {
    val seen = mapTo(mutableSetOf()) { it.trim().lowercase() }
    return this + input.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && seen.add(it) }
}

@Composable
internal fun NumberStepper(label: String, text: String, step: Int, limit: Int, minimum: Int = 0,
                           invalid: Boolean = text.invalidInt(), update: (String) -> Unit) {
    val number = text.positiveInt() ?: 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(label, text, Modifier.weight(1f), KeyboardType.Number, invalid = invalid, update = update)
        IconButton({ update(if (number > step) (number - step).toString() else "") }, enabled = number > minimum) {
            Text("−", Modifier.semantics { contentDescription = "Decrease $label" }, style = MaterialTheme.typography.titleLarge)
        }
        IconButton({ update(minOf(number + step, limit).toString()) }, enabled = !text.invalidInt() && number < limit) {
            Icon(Icons.Default.Add, "Increase $label")
        }
    }
}

@Composable
private fun OrderTitle(section: String, count: Int, active: String?, order: (String?) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        SectionTitle("$section · $count")
        if (count > 1 && (active == null || active == section)) {
            TextButton({ order(if (active == null) section else null) }) {
                Text(if (active == null) "Reorder" else "Done",
                    Modifier.semantics { contentDescription = if (active == null) "Reorder $section" else "Finish reordering $section" })
            }
        }
    }
}

@Composable
private fun IngredientDialog(row: Ingredient, pantry: List<String>, dismiss: () -> Unit, apply: (Ingredient) -> Unit) {
    var name by rememberSaveable(row.id) { mutableStateOf(row.name) }
    var amount by rememberSaveable(row.id) { mutableStateOf(row.quantity.editable()) }
    var unit by rememberSaveable(row.id) { mutableStateOf(row.unit) }
    var note by rememberSaveable(row.id) { mutableStateOf(row.note) }
    var mapping by rememberSaveable(row.id) { mutableStateOf(row.mappingLabel) }
    val quantity = amountFrom(amount)?.toDouble()?.takeIf { it.isFinite() && it > 0 }
    val invalid = amount.isNotBlank() && quantity == null
    AlertDialog(onDismissRequest = dismiss, title = { Text("Edit ingredient") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Name", name) { name = it }
            Field("Amount", amount, invalid = invalid) { amount = it }
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedTextField(unit, { unit = it }, Modifier.fillMaxWidth(), label = { Text("Unit") }, singleLine = true,
                    trailingIcon = { IconButton({ expanded = true }) { Icon(Icons.Default.ArrowDropDown, "Choose unit") } })
                DropdownMenu(expanded, { expanded = false }) {
                    DropdownMenuItem({ Text("No unit") }, { unit = ""; expanded = false })
                    Units.catalog.forEach { measure ->
                        DropdownMenuItem({ Text(measure.label) }, { unit = measure.label; expanded = false })
                    }
                }
            }
            Field("Preparation or note", note) { note = it }
            Text("Choose a pantry item if you store this ingredient under a different name.", style = MaterialTheme.typography.bodySmall)
            Field("Pantry link", mapping) { mapping = it }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(mapping.isBlank(), { mapping = "" }, { Text("Automatic") })
                pantry.forEach { food ->
                    FilterChip(mapping == food, { mapping = food }, { Text(food) })
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = name.isNotBlank() && !invalid, onClick = {
            apply(row.copy(name = name.trim(), quantity = quantity, unit = unit.trim(), note = note.trim(), mappingLabel = mapping.trim()))
        }) { Text("Done") }
    }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}
