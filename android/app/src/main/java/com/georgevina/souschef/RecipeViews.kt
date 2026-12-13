package com.georgevina.souschef

import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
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
internal fun ConfirmRemoval(title: String, action: String, dismiss: () -> Unit,
                            message: String? = null, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = if (message == null) null else ({ Text(message) }), confirmButton = {
        TextButton(confirm) { Text(action, color = MaterialTheme.colorScheme.error) }
    }, dismissButton = { TextButton(dismiss) { Text("Cancel") } })
}

@Composable
internal fun RecipeSearch(query: String, search: (String?) -> Unit, modifier: Modifier,
                          requestFocus: Boolean, focused: () -> Unit) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            requester.requestFocus()
            focused()
        }
    }
    fun close() {
        focus.clearFocus()
        search(null)
    }
    androidx.activity.compose.BackHandler { close() }
    val colors = MaterialTheme.colorScheme
    OutlinedTextField(query, search, modifier.padding(vertical = 4.dp).testTag("recipeSearch").focusRequester(requester),
        singleLine = true, leadingIcon = {
            IconButton(::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close recipe search") }
        },
        placeholder = { Text(if (largeText()) "Find a recipe" else "Recipes, tags or ingredients", maxLines = 1,
            overflow = TextOverflow.Ellipsis) },
        trailingIcon = if (query.isEmpty()) null else {
            { IconButton({ search("") }) { Icon(Icons.Default.Close, "Clear search") } }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = CircleShape, colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = colors.onSurface.copy(alpha = .055f),
            unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent))
}

@Composable
internal fun RecipeAddMenu(write: () -> Unit, start: (RecipeInput) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Box {
        FilledIconButton({ focus.clearFocus(); expanded = true }) { Icon(Icons.Default.Add, "Add recipe") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("New recipe") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                onClick = { expanded = false; write() })
            @Composable
            fun option(label: String, icon: Int, input: RecipeInput) {
                DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(painterResource(icon), null) },
                    onClick = { expanded = false; start(input) })
            }
            option("Import from a link", R.drawable.recipe_link, RecipeInput.Link)
            option("Scan a recipe", R.drawable.recipe_scan, RecipeInput.Scan)
            option("Paste recipe text", R.drawable.recipe_paste, RecipeInput.Text)
            HorizontalDivider()
            option("Recipe ideas", R.drawable.suggest, RecipeInput.Ideas)
        }
    }
}

@Composable
internal fun Favorite(recipe: Recipe, state: KitchenState, kitchen: Kitchen) {
    IconButton(onClick = { kitchen.favorite(state.selected, recipe.id, !recipe.favorited) }, enabled = !state.busy) {
        Icon(if (recipe.favorited) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
            if (recipe.favorited) "Unfavorite ${recipe.title}" else "Favorite ${recipe.title}",
            tint = if (recipe.favorited) favoriteColor() else MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun favoriteColor() = androidx.compose.ui.graphics.Color(
    if (androidx.compose.foundation.isSystemInDarkTheme()) 0xFFFF6492 else 0xFFD52D62)

private val Recipe.metadata: String get() = listOfNotNull(
    totalTimeMinutes?.let { "$it min" }, servings?.let { "Serves $it" }
).joinToString(" · ")

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun RecipeLibrary(state: KitchenState, kitchen: Kitchen, layout: CookLayout, glance: Boolean,
                           close: () -> Unit, today: java.time.LocalDate, days: Int, selected: Recipe?,
                           query: String, clearSearch: () -> Unit,
                           back: () -> Unit, edit: () -> Unit, startImport: (RecipeInput) -> Unit, open: (Recipe) -> Unit) {
    var filter by rememberSaveable { mutableStateOf("") }
    var period by rememberSaveable { mutableStateOf(RecipePeriod.Month) }
    // Preserve the anchor through edits, detail views and rotation. A different
    // result set starts at the top even when it contains the old first card.
    val grid = rememberSaveable(query, filter, period.takeIf { filter == "popular" },
        saver = LazyGridState.Saver) { LazyGridState() }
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
            RecipeDetail(selected, state, kitchen, back, edit, embedded = true)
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
            RecipeGrid(state, kitchen, query, clearSearch, filter, ::toggle, stats, grid, open)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun RecipeGrid(state: KitchenState, kitchen: Kitchen, query: String, clearSearch: () -> Unit,
                       filter: String, toggle: (String) -> Unit, stats: RecipeStats, grid: LazyGridState,
                       open: (Recipe) -> Unit) {
    val context = LocalContext.current
    val tags = remember(stats) { stats.tags.map { it.first }.sorted().take(20) }
    val recipes = remember(stats, query, filter) { stats.visible(query, filter) }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val selectedChip = remember { BringIntoViewRequester() }
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    LaunchedEffect(filter, scale) { selectedChip.bringIntoView() }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable
        fun chip(value: String, title: String, leading: @Composable (() -> Unit)? = null) {
            val selected = filter == value
            val ink = if (selected) colors.onPrimary else colors.primary
            val active = selected && value.isNotEmpty()
            CompositionLocalProvider(LocalContentColor provides ink) {
                val target = if (selected) Modifier.bringIntoViewRequester(selectedChip) else Modifier
                Row(target.heightIn(min = 48.dp).selectable(selected, role = Role.Button) {
                    focus.clearFocus()
                    toggle(value)
                }, verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.background(if (selected) colors.primary else colors.primary.copy(alpha = .12f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        leading?.invoke()
                        Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        if (active && value in insightFilters)
                            Icon(Icons.Default.Close, "Clear filter", Modifier.size(16.dp))
                    }
                }
            }
        }
        val selectedTag = filter.takeIf { it.startsWith("tag:") }?.removePrefix("tag:")
        insightFilters[filter]?.let { title ->
            chip(filter, title) { RecipeFilterIcon(filter, Modifier.size(15.dp)) }
        }
        if (selectedTag != null) chip(filter, selectedTag) { Text("#", style = MaterialTheme.typography.labelMedium) }
        chip("", "All")
        chip("favorite", "Favorites") { Icon(Icons.Default.Favorite, null, Modifier.size(14.dp)) }
        chip("ready", "Ready to cook") { Icon(Icons.Default.CheckCircle, null, Modifier.size(14.dp)) }
        for (tag in tags) if (tag != selectedTag) {
            chip("tag:$tag", tag) { Text("#", style = MaterialTheme.typography.labelMedium) }
        }
    }
    LazyVerticalGrid(GridCells.Adaptive(152.dp * scale), modifier = Modifier.testTag("recipeGrid"),
        state = grid, horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (recipes.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                InfoPanel("No matches", "Try another ingredient or filter.")
                TextButton({ focus.clearFocus(); clearSearch(); toggle("") }) { Text("Show all") }
            }
        }
        items(recipes, key = { it.id }) { recipe ->
            var menu by remember { mutableStateOf(false) }
            var publishing by rememberSaveable { mutableStateOf(false) }
            if (publishing) ShareRecipeSheet(recipe, kitchen) { publishing = false }
            fun favorite() = kitchen.favorite(state.selected, recipe.id, !recipe.favorited)
            Surface(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.testTag("recipeCard-${recipe.id}").semantics {
                    if (!state.busy && !recipe.favorited) customActions = listOf(
                        CustomAccessibilityAction("Favorite") { favorite(); true })
                }.combinedClickable(enabled = !state.busy, onClick = {
                    focus.clearFocus()
                    open(recipe)
                },
                    onLongClickLabel = "Recipe actions", onLongClick = { menu = true })) {
                    Box {
                        RecipeImage(recipe, Modifier.fillMaxWidth().height(120.dp))
                        if (recipe.favorited) IconButton({ favorite() }, Modifier.align(Alignment.TopEnd),
                            enabled = !state.busy) {
                            Icon(Icons.Default.Favorite, "Unfavorite ${recipe.title}",
                                Modifier.size(30.dp).background(colors.surface.copy(alpha = .9f), CircleShape).padding(7.dp),
                                tint = favoriteColor())
                        }
                    }
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            minLines = 2, maxLines = if (largeText()) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            recipe.totalTimeMinutes?.let {
                                Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(painterResource(R.drawable.timer), null, Modifier.size(14.dp))
                                    Text(" $it min", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                }
                            }
                            if (recipe.ingredients.isNotEmpty()) {
                                val plan = state.plans.getValue(recipe.id)
                                val color = if (plan.ready) colors.primary else insightOrange()
                                val status = when {
                                    plan.ready -> "Ready"
                                    plan.checks.isNotEmpty() -> plan.label
                                    else -> "Need ${plan.missing.size}"
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (plan.ready) Icon(Icons.Default.CheckCircle, null, Modifier.size(14.dp), tint = color)
                                    Text(status, Modifier.padding(start = 3.dp),
                                        style = MaterialTheme.typography.labelMedium, color = color)
                                }
                            }
                        }
                    }
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(if (recipe.favorited) "Unfavorite" else "Favorite") }, {
                        menu = false
                        favorite()
                    })
                    val plan = state.plans.getValue(recipe.id)
                    DropdownMenuItem({ Text("Add missing to list") }, {
                        menu = false
                        kitchen.applyPlan(state.selected, recipe, 1.0, plan) { count ->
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
                        kitchen.removeRecipe(recipe, state.selected) {}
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

internal fun Recipe.shareText() = buildString {
    appendLine(title)
    if (metadata.isNotBlank()) appendLine(metadata)
    if (summary.isNotBlank()) appendLine(summary)
    if (ingredients.isNotEmpty()) appendLine("\nIngredients")
    ingredients.forEach { appendLine(it.line()) }
    if (steps.isNotEmpty()) appendLine("\nSteps")
    steps.forEachIndexed { i, step -> appendLine("${i + 1}. ${step.text}") }
    if (sourceURL.isNotBlank()) appendLine(sourceURL)
}
