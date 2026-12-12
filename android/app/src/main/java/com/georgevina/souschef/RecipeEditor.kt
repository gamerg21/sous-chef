package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
    var tags by rememberSaveable { mutableStateOf(initial.tags.joinToString(", ")) }
    var kcal by rememberSaveable { mutableStateOf(initial.caloriesKcal.editable()) }
    var protein by rememberSaveable { mutableStateOf(initial.proteinGrams.editable()) }
    var carbs by rememberSaveable { mutableStateOf(initial.carbsGrams.editable()) }
    var fat by rememberSaveable { mutableStateOf(initial.fatGrams.editable()) }
    var ingredient by rememberSaveable { mutableStateOf("") }
    var step by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val additions = remember(ingredient) {
        ingredient.lines().filter(String::isNotBlank).map(IngredientParser::parse)
    }
    val instructions = remember(step) {
        step.lines().map(String::trim).filter(String::isNotBlank).map { RecipeStep(it) }
    }
    val valid = draft.title.isNotBlank() && !servings.invalidInt() && !minutes.invalidInt() &&
        listOf(kcal, protein, carbs, fat).none { it.invalidNutrition() } && additions.none { it.name.isBlank() }
    fun result() = draft.copy(
        servings = servings.positiveInt(), totalTimeMinutes = minutes.positiveInt(),
        tags = tags.split(",").map(String::trim).filter(String::isNotEmpty).distinctBy { it.lowercase() },
        caloriesKcal = kcal.nutrient(), proteinGrams = protein.nutrient(), carbsGrams = carbs.nutrient(), fatGrams = fat.nutrient(),
        ingredients = draft.ingredients + additions, steps = draft.steps + instructions
    )
    fun leave() {
        if (state.busy) return
        if (result() != initial || servings.invalidInt() || minutes.invalidInt() ||
            listOf(kcal, protein, carbs, fat).any { it.invalidNutrition() }) discard = true else close()
    }
    BackHandler { leave() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = ::leave) { Text("Cancel") }
                Text(if (importHint != null) "Review recipe" else if (original == null) "New recipe" else "Edit recipe", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { save(result()) }, enabled = valid && !loading && !state.busy) { Text("Save") }
            }
            if (state.error) Text("Couldn’t save. Check your storage and retry.", color = MaterialTheme.colorScheme.error)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!importHint.isNullOrBlank()) Text(importHint, color = MaterialTheme.colorScheme.primary)
                Field("Recipe title", draft.title) { draft = draft.copy(title = it) }
                PhotoEditor(draft.photo, loading || state.busy, { loading = it }) { draft = draft.copy(photo = it) }
                Field("Description", draft.summary, multiline = true) { draft = draft.copy(summary = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Servings", servings, Modifier.weight(1f), KeyboardType.Number, invalid = servings.invalidInt()) { servings = it }
                    Field("Minutes", minutes, Modifier.weight(1f), KeyboardType.Number, invalid = minutes.invalidInt()) { minutes = it }
                }
                SectionTitle("Ingredients")
                draft.ingredients.forEachIndexed { i, line ->
                    EditableRow(line.line() + line.mappingLabel.takeIf { it.isNotBlank() }?.let { "\nPantry · $it" }.orEmpty(),
                        i, draft.ingredients.size, { editing = line.id }) { offset ->
                        draft = draft.copy(ingredients = draft.ingredients.moveOrRemove(i, offset))
                    }
                }
                Field("One ingredient per line", ingredient, multiline = true) { ingredient = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Try 1½ cups flour", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = additions.isNotEmpty() && additions.none { it.name.isBlank() }, onClick = {
                        draft = draft.copy(ingredients = draft.ingredients + additions)
                        ingredient = ""
                    }) { Text("Add ingredient") }
                }
                SectionTitle("Steps")
                draft.steps.forEachIndexed { i, row ->
                    EditableRow("${i + 1}. ${row.text}", i, draft.steps.size, { editing = row.id }) { offset ->
                        draft = draft.copy(steps = draft.steps.moveOrRemove(i, offset))
                    }
                }
                Field("One step per line", step, multiline = true) { step = it }
                TextButton(enabled = instructions.isNotEmpty(), onClick = {
                    draft = draft.copy(steps = draft.steps + instructions)
                    step = ""
                }) { Text("Add step") }
                Field("Tags, separated by commas", tags) { tags = it }
                SectionTitle("Nutrition per serving")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("Calories", kcal, Modifier.weight(1f), KeyboardType.Decimal, invalid = kcal.invalidNutrition()) { kcal = it }
                    Field("Protein (g)", protein, Modifier.weight(1f), KeyboardType.Decimal, invalid = protein.invalidNutrition()) { protein = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("Carbs (g)", carbs, Modifier.weight(1f), KeyboardType.Decimal, invalid = carbs.invalidNutrition()) { carbs = it }
                    Field("Fat (g)", fat, Modifier.weight(1f), KeyboardType.Decimal, invalid = fat.invalidNutrition()) { fat = it }
                }
                Field("Source URL", draft.sourceURL, type = KeyboardType.Uri) { draft = draft.copy(sourceURL = it) }
                Field("Notes", draft.notes, multiline = true) { draft = draft.copy(notes = it) }
            }
        }
    }
    if (discard) ConfirmRemoval("Discard changes?", "Discard", { discard = false }, close)
    draft.ingredients.find { it.id == editing }?.let { row ->
        IngredientDialog(row, state.items, { editing = null }) { edited ->
            draft = draft.copy(ingredients = draft.ingredients.map { if (it.id == row.id) edited else it })
            editing = null
        }
    }
    draft.steps.find { it.id == editing }?.let { row ->
        var text by rememberSaveable(row.id) { mutableStateOf(row.text) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Edit step") },
            text = { Field("Instructions", text, multiline = true) { text = it } },
            confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = {
                draft = draft.copy(steps = draft.steps.map { if (it.id == row.id) row.copy(text = text.trim()) else it })
                editing = null
            }) { Text("Done") } }, dismissButton = { TextButton({ editing = null }) { Text("Cancel") } })
    }
}

private fun <T> List<T>.moveOrRemove(index: Int, offset: Int) = toMutableList().apply {
    val value = removeAt(index)
    if (offset != 0) add(index + offset, value)
}

@Composable
private fun EditableRow(text: String, index: Int, count: Int, edit: () -> Unit, change: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = edit, modifier = Modifier.weight(1f)) {
            Text(text, Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.primary)
        }
        if (index > 0) IconButton({ change(-1) }) { Icon(Icons.Default.KeyboardArrowUp, "Move up") }
        if (index < count - 1) IconButton({ change(1) }) { Icon(Icons.Default.KeyboardArrowDown, "Move down") }
        IconButton({ change(0) }) { Icon(Icons.Default.Close, "Remove $text") }
    }
}

@Composable
private fun IngredientDialog(row: Ingredient, stock: List<Food>, dismiss: () -> Unit, apply: (Ingredient) -> Unit) {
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
            Field("Unit", unit) { unit = it }
            Field("Preparation or note", note) { note = it }
            Field("Pantry link", mapping) { mapping = it }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(mapping.isBlank(), { mapping = "" }, { Text("Automatic") })
                stock.filterNot { it.shopping }.map { it.name }.distinct().sorted().forEach { food ->
                    FilterChip(mapping == food, { mapping = food }, { Text(food) })
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = name.isNotBlank() && !invalid, onClick = {
            apply(row.copy(name = name.trim(), quantity = quantity, unit = unit.trim().ifBlank {
                if (quantity != null) "each" else ""
            }, note = note.trim(), mappingLabel = mapping.trim()))
        }) { Text("Done") }
    }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}
