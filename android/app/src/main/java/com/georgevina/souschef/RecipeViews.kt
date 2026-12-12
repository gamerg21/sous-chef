package com.georgevina.souschef

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
internal fun ConfirmRemoval(title: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, confirmButton = {
        TextButton(confirm) { Text(action, color = MaterialTheme.colorScheme.error) }
    }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable
private fun Favorite(recipe: Recipe, enabled: Boolean, save: (Recipe) -> Unit) {
    IconButton(onClick = { save(recipe.copy(favorited = !recipe.favorited)) }, enabled = enabled) {
        Icon(if (recipe.favorited) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
            if (recipe.favorited) "Unfavorite ${recipe.title}" else "Favorite ${recipe.title}",
            tint = MaterialTheme.colorScheme.primary)
    }
}

private val Recipe.metadata: String get() = listOfNotNull(
    totalTimeMinutes?.let { "$it min" }, servings?.let { "Serves $it" }
).joinToString(" · ")

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun RecipeLibrary(state: KitchenState, kitchen: Kitchen, open: (Recipe) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    val tags = remember(state.recipes) { state.recipes.flatMap { it.tags }.distinct().sorted().take(20) }
    val recipes = state.recipes.filter {
        it.matches(query) && when (filter) {
            "" -> true
            "ready" -> state.plans[it.id]?.ready == true
            "favorite" -> it.favorited
            else -> filter.removePrefix("tag:") in it.tags
        }
    }
    if (state.recipes.isEmpty()) {
        if (!state.busy) InfoPanel("Your recipe book", "Save a recipe with ingredients and steps to cook from your pantry.")
        return
    }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null) }, placeholder = { Text("Recipe, ingredient or tag") },
        shape = RoundedCornerShape(18.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(filter == "", { filter = "" }, { Text("All") })
        FilterChip(filter == "favorite", { filter = "favorite" }, { Text("Favorites") })
        FilterChip(filter == "ready", { filter = "ready" }, { Text("Ready") })
        for (tag in tags) FilterChip(filter == "tag:$tag", { filter = "tag:$tag" }, { Text(tag) })
    }
    if (recipes.isEmpty()) {
        InfoPanel("No matches", "Try another ingredient or filter.")
        TextButton({ query = ""; filter = "" }) { Text("Show all") }
    }
    LazyVerticalGrid(GridCells.Adaptive(160.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 100.dp)) {
        items(recipes, key = { it.id }) { recipe ->
            var menu by remember { mutableStateOf(false) }
            Surface(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.combinedClickable(enabled = !state.busy, onClick = { open(recipe) },
                    onLongClickLabel = "Recipe actions", onLongClick = { menu = true })) {
                    KitchenPhoto(recipe.photo, 550, Modifier.fillMaxWidth().aspectRatio(1.4f))
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (recipe.ingredients.size == 1) "1 ingredient" else "${recipe.ingredients.size} ingredients", Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Favorite(recipe, !state.busy) { kitchen.saveRecipe(it) }
                    }
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (recipe.metadata.isNotEmpty()) Text(recipe.metadata, style = MaterialTheme.typography.bodySmall)
                        if (recipe.ingredients.isNotEmpty()) Text(state.plans.getValue(recipe.id).label,
                            style = MaterialTheme.typography.labelMedium)
                        recipe.tags.firstOrNull()?.let { Text(it, color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium) }
                    }
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(if (recipe.favorited) "Unfavorite" else "Favorite") }, {
                        menu = false
                        kitchen.saveRecipe(recipe.copy(favorited = !recipe.favorited))
                    })
                    val plan = state.plans.getValue(recipe.id)
                    DropdownMenuItem({ Text("Add missing to list") }, {
                        menu = false
                        kitchen.applyPlan(recipe, 1.0, plan, cook = false, addMissing = true) { count ->
                            val text = if (count == 0) "Already on your list" else "Shopping list updated"
                            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }, enabled = plan.missing.isNotEmpty())
                    DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, {
                        menu = false
                        kitchen.removeRecipe(recipe) {}
                    })
                }
            }
        }
    }
}

private fun Recipe.shareText() = buildString {
    appendLine(title)
    if (metadata.isNotBlank()) appendLine(metadata)
    if (summary.isNotBlank()) appendLine(summary)
    if (ingredients.isNotEmpty()) appendLine("\nIngredients")
    ingredients.forEach { appendLine(it.line()) }
    if (steps.isNotEmpty()) appendLine("\nSteps")
    steps.forEachIndexed { i, step -> appendLine("${i + 1}. ${step.text}") }
    if (sourceURL.isNotBlank()) appendLine(sourceURL)
}

@Composable
internal fun RecipeDetail(recipe: Recipe, state: KitchenState, kitchen: Kitchen, close: () -> Unit, edit: () -> Unit) {
    val base = recipe.servings ?: 1
    var portions by rememberSaveable(recipe.id, base) { mutableIntStateOf(base) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val scale = portions.toDouble() / base
    val context = LocalContext.current
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to recipes") }
                Spacer(Modifier.weight(1f))
                Favorite(recipe, !state.busy) { kitchen.saveRecipe(it) }
                IconButton({
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, recipe.shareText())
                    context.startActivity(Intent.createChooser(send, recipe.title))
                }) { Icon(Icons.Default.Share, "Share recipe") }
                TextButton(edit, enabled = !state.busy) { Text("Edit") }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KitchenPhoto(recipe.photo, 1600, Modifier.fillMaxWidth().aspectRatio(1.6f), recipe.title + " photo")
                Text(recipe.title, style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold)
                if (state.error) Text("Couldn’t update recipe. Try again.", color = MaterialTheme.colorScheme.error)
                if (recipe.metadata.isNotEmpty()) Text(recipe.metadata, color = MaterialTheme.colorScheme.primary)
                if (recipe.summary.isNotBlank()) Text(recipe.summary)
                if (recipe.tags.isNotEmpty()) Text(recipe.tags.joinToString(" · "), style = MaterialTheme.typography.labelLarge)
                if (recipe.ingredients.isNotEmpty()) {
                    SectionTitle("Ingredients")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton({ portions-- }, enabled = portions > 1) { Text("−") }
                        Text(if (recipe.servings == null) "$portions× recipe" else if (portions == 1) "1 serving" else "$portions servings",
                            Modifier.padding(horizontal = 14.dp))
                        OutlinedButton({ portions++ }, enabled = portions < Int.MAX_VALUE) { Text("+") }
                    }
                    RecipeActions(recipe, scale, state, kitchen)
                    recipe.ingredients.forEach { line ->
                        Text(line.line(scale))
                        if (line.mappingLabel.isNotBlank()) Text("Pantry · ${line.mappingLabel}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (recipe.ingredients.isEmpty()) RecipeActions(recipe, scale, state, kitchen)
                if (recipe.steps.isNotEmpty()) SectionTitle("Steps")
                recipe.steps.forEachIndexed { i, row ->
                    Row {
                        Text("${i + 1}", Modifier.widthIn(min = 30.dp), color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold)
                        Text(row.text)
                    }
                }
                RecipeNutritionCard(recipe, state.items)
                if (recipe.notes.isNotBlank()) { SectionTitle("Notes"); Text(recipe.notes) }
                if (recipe.communityAuthor.isNotBlank()) Text("Shared by " + recipe.communityAuthor)
                if (recipe.sourceURL.isNotBlank()) { SectionTitle("Source"); Text(recipe.sourceURL) }
                TextButton({ deleting = true }, enabled = !state.busy) {
                    Text("Delete recipe", color = MaterialTheme.colorScheme.error)
                }
            }
            ResumeBar(state, kitchen)
        }
    }
    if (deleting) ConfirmRemoval("Delete ${recipe.title}?", "Delete", { deleting = false }) {
        deleting = false
        kitchen.removeRecipe(recipe, close)
    }
}
