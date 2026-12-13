package com.georgevina.souschef

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }.padding(top = 8.dp))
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
internal fun RecipeLibrary(state: KitchenState, kitchen: Kitchen, layout: CookLayout, glance: Boolean,
                           close: () -> Unit, today: java.time.LocalDate, days: Int, selected: Recipe?,
                           back: () -> Unit, edit: () -> Unit, startImport: (RecipeInput) -> Unit, open: (Recipe) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    var period by rememberSaveable { mutableStateOf(RecipePeriod.Month) }
    val stats = remember(state.recipes, state.items, state.plans, state.meals, today, days, period) {
        RecipeStats(state, today, days, period)
    }
    fun toggle(next: String) {
        filter = if (filter == next) "" else next
        back()
        close()
    }
    GlancePanes(layout, glance, close, insights = {
        RecipeInsights(stats, layout, close, filter, ::toggle, period, { period = it }) {
            close()
            open(it)
        }
    }) {
        if (selected != null) key(selected.id) {
            RecipeDetail(selected, state, kitchen, back, edit)
        } else if (state.recipes.isEmpty()) {
            if (!state.busy) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoPanel("Your recipe book", "Import a link, scan a cookbook page, paste a recipe or write your own.")
                Button({ startImport(RecipeInput.Link) }, Modifier.fillMaxWidth()) { Text("Import from a link") }
                OutlinedButton({ startImport(RecipeInput.Scan) }, Modifier.fillMaxWidth()) { Text("Scan a cookbook page") }
                OutlinedButton({ startImport(RecipeInput.Text) }, Modifier.fillMaxWidth()) { Text("Paste a recipe") }
                OutlinedButton({ startImport(RecipeInput.Ideas) }, Modifier.fillMaxWidth()) { Text("Recipe ideas") }
                TextButton(edit, Modifier.fillMaxWidth()) { Text("Write one") }
            }
        } else Column(Modifier.fillMaxSize()) {
            RecipeGrid(state, kitchen, query, { query = it }, filter, ::toggle, stats, open)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun RecipeGrid(state: KitchenState, kitchen: Kitchen, query: String, search: (String) -> Unit,
                       filter: String, toggle: (String) -> Unit, stats: RecipeStats, open: (Recipe) -> Unit) {
    val context = LocalContext.current
    val tags = remember(stats) { stats.tags.map { it.first }.sorted().take(20) }
    val recipes = remember(stats, query, filter) { stats.visible(query, filter) }
    OutlinedTextField(query, search, Modifier.fillMaxWidth(), singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null) }, placeholder = { Text(if (largeText()) "Find a recipe" else "Recipe, ingredient or tag") },
        shape = RoundedCornerShape(18.dp))
    val scroll = rememberScrollState()
    LaunchedEffect(filter) { scroll.scrollTo(0) }
    Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        insightFilters[filter]?.let { title ->
            FilterChip(true, { toggle(filter) }, { Text(title) },
                trailingIcon = { Icon(Icons.Default.Close, "Clear filter", Modifier.size(18.dp)) })
        }
        FilterChip(filter == "", { toggle("") }, { Text("All") })
        FilterChip(filter == "favorite", { toggle("favorite") }, { Text("Favorites") })
        FilterChip(filter == "ready", { toggle("ready") }, { Text("Ready to cook") })
        val selectedTag = filter.takeIf { it.startsWith("tag:") }?.removePrefix("tag:")
        val visibleTags = if (selectedTag == null) tags else listOf(selectedTag) + (tags - selectedTag)
        for (tag in visibleTags) FilterChip(filter == "tag:$tag", { toggle("tag:$tag") }, { Text(tag) })
    }
    if (recipes.isEmpty()) {
        InfoPanel("No matches", "Try another ingredient or filter.")
        TextButton({ search(""); toggle("") }) { Text("Show all") }
    }
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    LazyVerticalGrid(GridCells.Adaptive(160.dp * scale), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(recipes, key = { it.id }) { recipe ->
            var menu by remember { mutableStateOf(false) }
            var publishing by rememberSaveable { mutableStateOf(false) }
            if (publishing) ShareRecipeSheet(recipe, kitchen) { publishing = false }
            Surface(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.combinedClickable(enabled = !state.busy, onClick = { open(recipe) },
                    onLongClickLabel = "Recipe actions", onLongClick = { menu = true })) {
                    Box {
                        RecipeImage(recipe, Modifier.fillMaxWidth().height(120.dp))
                        Box(Modifier.align(Alignment.TopEnd).padding(6.dp)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = .9f), CircleShape)) {
                            Favorite(recipe, !state.busy) { kitchen.saveRecipe(it) }
                        }
                    }
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(recipe.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            minLines = 2, maxLines = if (largeText()) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            recipe.totalTimeMinutes?.let {
                                Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(painterResource(R.drawable.timer), null, Modifier.size(14.dp))
                                    Text(" $it min", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (recipe.ingredients.isEmpty()) Text("0 ingredients", style = MaterialTheme.typography.labelMedium)
                            else {
                                val missing = state.plans.getValue(recipe.id).missing.size
                                val color = if (missing == 0) MaterialTheme.colorScheme.primary else insightOrange()
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (missing == 0) Icon(Icons.Default.CheckCircle, null, Modifier.size(14.dp), tint = color)
                                    Text(if (missing == 0) "Ready" else "Need $missing", Modifier.padding(start = 3.dp),
                                        style = MaterialTheme.typography.labelMedium, color = color)
                                }
                            }
                        }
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
                    DropdownMenuItem({ Text("Publish to community") }, {
                        menu = false
                        publishing = true
                    }, enabled = !state.busy)
                    DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, {
                        menu = false
                        kitchen.removeRecipe(recipe) {}
                    })
                }
            }
        }
    }
}

@Composable
internal fun RecipeImage(recipe: Recipe, modifier: Modifier, size: Int = 600) {
    val brand = MaterialTheme.colorScheme.primary
    Box(modifier.background(Brush.linearGradient(listOf(brand.copy(alpha = .28f), brand.copy(alpha = .08f)))),
        contentAlignment = Alignment.Center) {
        if (recipe.photo == null) {
            Icon(painterResource(R.drawable.cutlery), null, Modifier.size(if (size <= 200) 20.dp else 32.dp),
                tint = brand.copy(alpha = .7f))
        } else KitchenPhoto(recipe.photo, size, Modifier.fillMaxSize(), recipe.title + " photo", rounded = false)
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
    var publishing by rememberSaveable(recipe.id) { mutableStateOf(false) }
    if (publishing) ShareRecipeSheet(recipe, kitchen) { publishing = false }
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
                RecipeImage(recipe, Modifier.fillMaxWidth().height(240.dp), 1600)
                Text(recipe.title, style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold)
                if (state.error) Text("Couldn’t update recipe. Try again.", color = MaterialTheme.colorScheme.error)
                if (recipe.metadata.isNotEmpty()) Text(recipe.metadata, color = MaterialTheme.colorScheme.primary)
                if (state.serverName != null) SavedCopyNotice(kitchen.serverUpdates, state, kitchen.communityConfig, recipe.id)
                if (state.copies.isNotEmpty()) SavedCopyNotice(kitchen.updates, state, kitchen.communityConfig, recipe.id)
                TextButton({ publishing = true }, enabled = !state.busy) { Text("Publish to community") }
                RecipeChatButton(recipe, state.selected)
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
