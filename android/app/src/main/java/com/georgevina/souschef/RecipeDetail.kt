package com.georgevina.souschef

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.window.layout.FoldingFeature
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun RecipeDetail(recipe: Recipe, state: KitchenState, kitchen: Kitchen, close: () -> Unit,
                          edit: () -> Unit, embedded: Boolean = false, fold: FoldingFeature? = separatingFold()) {
    val base = recipe.servings?.coerceAtLeast(1) ?: 1
    var portions by rememberSaveable(recipe.id, base) { mutableIntStateOf(base) }
    val scale = portions.toDouble() / base
    val plan = remember(recipe, state.items, scale) { kitchen.preview(recipe, scale, state.items) }
    var expanded by rememberSaveable(recipe.id) { mutableStateOf(false) }
    var deleting by rememberSaveable(state.selected, recipe.id) { mutableStateOf(false) }
    var publishing by rememberSaveable(state.selected, recipe.id) { mutableStateOf(false) }
    var planning by rememberSaveable(state.selected, recipe.id) { mutableStateOf(false) }
    val ask = recipeChatAction(recipe, state.selected)
    val context = LocalContext.current
    val full = !embedded || expanded
    val density = LocalDensity.current
    val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
    val content: @Composable () -> Unit = {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.safeDrawingPadding()) {
                val layout = when {
                    !full -> CookLayout.Single
                    horizontal -> CookLayout.Stacked
                    fold != null -> CookLayout.Beside
                    else -> cookLayout(maxWidth.value / density.fontScale.coerceAtLeast(1f), false)
                }
                val gap = with(density) {
                    if (fold == null) 0.dp else (if (horizontal) fold.bounds.height() else fold.bounds.width()).toDp()
                }
                val header: @Composable () -> Unit = {
                    DetailToolbar(recipe, state, kitchen, if (expanded) ({ expanded = false }) else close, edit,
                        expand = if (embedded && !expanded) ({ expanded = true }) else null,
                        schedule = { planning = true }, ask = ask, publish = { publishing = true },
                        remove = { deleting = true })
                }
                val intro: @Composable () -> Unit = {
                    RecipeHeader(recipe, state, kitchen, layout)
                    RecipeReadiness(recipe, plan, scale, kitchen, state)
                }
                val directions: @Composable () -> Unit = {
                    RecipeDirections(recipe, plan, portions, scale) { portions = it }
                }
                val extra: @Composable () -> Unit = {
                    RecipeExtras(recipe, state)
                }
                val start: @Composable () -> Unit = { CookingAction(recipe, scale, state, kitchen) }
                val spacing = Arrangement.spacedBy(16.dp)
                val scroll = Modifier.recipeScroll()
                val second = Modifier.recipeScroll()
                Column(Modifier.fillMaxSize()) {
                    when (layout) {
                        CookLayout.Beside -> Row(Modifier.weight(1f)) {
                            Column(Modifier.weight(1f)) {
                                header()
                                Column(Modifier.weight(1f).then(scroll), verticalArrangement = spacing) { intro(); extra() }
                                start()
                            }
                            if (gap.value > 0) Spacer(Modifier.width(gap)) else VerticalDivider()
                            Column(Modifier.weight(1f).then(second), verticalArrangement = spacing) { directions() }
                        }
                        CookLayout.Stacked -> {
                            Column(Modifier.weight(1f)) {
                                header()
                                Column(scroll, verticalArrangement = spacing) { intro(); extra() }
                            }
                            Spacer(Modifier.height(gap))
                            HorizontalDivider()
                            Column(Modifier.weight(1f)) {
                                Column(Modifier.weight(1f).then(second), verticalArrangement = spacing) { directions() }
                                start()
                            }
                        }
                        CookLayout.Single -> {
                            header()
                            Column(Modifier.weight(1f).then(scroll), verticalArrangement = spacing) {
                                intro()
                                directions()
                                extra()
                            }
                            start()
                        }
                    }
                    // In the library the surrounding scaffold already owns the resume bar.
                    if (full && (state.session?.recipeId != recipe.id || state.session.timers.isNotEmpty())) {
                        ResumeBar(state, kitchen)
                    }
                }
            }
        }
    }
    BackHandler(onBack = close)
    if (embedded && expanded) Dialog({ expanded = false }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) { content() } else content()
    if (publishing) ShareRecipeSheet(recipe, kitchen) { publishing = false }
    if (planning) MealEditor(recipe, LocalDate.now(), null, state, kitchen, { planning = false }) {
        planning = false
        Toast.makeText(context, "Meal added for $it", Toast.LENGTH_SHORT).show()
    }
    if (deleting) {
        val meals = state.meals.count { it.recipeId == recipe.id }
        val shared = !state.offline && (kitchen.currentHousehold != null || state.serverName != null)
        val message = buildString {
            append(if (shared) "Syncing removes this recipe for everyone in this kitchen."
                else "This removes the recipe from your kitchen.")
            if (meals > 0) append(if (meals == 1) " One linked meal will also be removed."
                else " $meals linked meals will also be removed.")
        }
        ConfirmRemoval("Delete ${recipe.title}?", "Delete", { deleting = false }, message) {
            deleting = false
            kitchen.removeRecipe(recipe, state.selected, close)
        }
    }
}

@Composable
private fun Modifier.recipeScroll() = fillMaxWidth().verticalScroll(rememberScrollState())
    .padding(horizontal = 18.dp, vertical = 12.dp)

@Composable
private fun DetailToolbar(recipe: Recipe, state: KitchenState, kitchen: Kitchen, back: () -> Unit,
                          edit: () -> Unit, expand: (() -> Unit)?, schedule: () -> Unit,
                          ask: (() -> Unit)?, publish: () -> Unit, remove: () -> Unit) {
    val context = LocalContext.current
    var more by remember(state.selected, recipe.id) { mutableStateOf(false) }
    fun choose(action: () -> Unit) {
        more = false
        action()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to recipes") }
        Spacer(Modifier.weight(1f))
        if (expand != null) IconButton(expand) { Icon(painterResource(R.drawable.expand_recipe), "Expand recipe") }
        Favorite(recipe, state, kitchen)
        Box {
            IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "Recipe actions") }
            DropdownMenu(more, { more = false }, modifier = Modifier.widthIn(min = 216.dp)) {
                DropdownMenuItem({ Text("Edit") }, { choose(edit) }, enabled = !state.busy,
                    leadingIcon = { Icon(Icons.Default.Edit, null) })
                DropdownMenuItem({ Text("Add to Plan") }, { choose(schedule) }, enabled = !state.busy,
                    leadingIcon = { Icon(Icons.Default.DateRange, null) })
                if (ask != null) DropdownMenuItem({ Text("Ask Sous Chef") }, { choose(ask) },
                    leadingIcon = { Icon(painterResource(R.drawable.suggest), null) })
                DropdownMenuItem({ Text("Share") }, {
                    more = false
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, recipe.title).putExtra(Intent.EXTRA_TEXT, recipe.shareText())
                    try {
                        context.startActivity(Intent.createChooser(send, recipe.title))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "No sharing app available", Toast.LENGTH_SHORT).show()
                    }
                }, leadingIcon = { Icon(Icons.Default.Share, null) })
                DropdownMenuItem({ Text("Publish to community") }, { choose(publish) }, enabled = !state.busy,
                    leadingIcon = { Icon(painterResource(R.drawable.community), null) })
                HorizontalDivider()
                DropdownMenuItem({ Text("Delete recipe", color = MaterialTheme.colorScheme.error) },
                    { choose(remove) }, enabled = !state.busy, leadingIcon = {
                        Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                    })
            }
        }
    }
}

@Composable
private fun RecipeHeader(recipe: Recipe, state: KitchenState, kitchen: Kitchen, layout: CookLayout) {
    val colors = MaterialTheme.colorScheme
    val heading: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(recipe.title, Modifier.semantics { heading() },
                style = if (largeText()) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold)
            if (recipe.summary.isNotBlank()) Text(recipe.summary, color = colors.onSurfaceVariant)
            if (recipe.communityAuthor.isNotBlank()) Text("Shared by " + recipe.communityAuthor,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (layout == CookLayout.Stacked && !largeText()) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RecipeImage(recipe, Modifier.size(200.dp).clip(RoundedCornerShape(22.dp)), 1200)
            Box(Modifier.weight(1f)) { heading() }
        }
    } else {
        val height = when {
            recipe.photo == null -> if (largeText()) 72.dp else 132.dp
            layout == CookLayout.Beside -> 200.dp
            largeText() -> 180.dp
            else -> 240.dp
        }
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(22.dp))) {
            RecipeImage(recipe, Modifier.fillMaxSize(), 1600)
            if (layout == CookLayout.Single) {
                val surface = colors.surface
                Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0.5f to surface.copy(alpha = 0f), 1f to surface)))
            }
        }
        heading()
    }
    if (state.error) Text("Couldn’t update recipe. Try again.", color = colors.error)
    if (recipe.totalTimeMinutes != null || recipe.caloriesKcal != null || recipe.lastCookedAt != null || recipe.tags.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable
            fun chip(label: String, tint: androidx.compose.ui.graphics.Color = colors.onSurfaceVariant, icon: @Composable () -> Unit) {
                Surface(shape = CircleShape, color = tint.copy(alpha = .10f), contentColor = tint) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        icon()
                        Text(label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            recipe.totalTimeMinutes?.let { chip("$it min", colors.primary) { Icon(painterResource(R.drawable.timer), null, Modifier.size(14.dp)) } }
            recipe.caloriesKcal?.let { chip("${it.toInt()} kcal", insightOrange()) { Icon(painterResource(R.drawable.cook), null, Modifier.size(14.dp)) } }
            recipe.lastCookedAt?.let {
                val day = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
                val whenCooked = when (val days = LocalDate.now().toEpochDay() - day.toEpochDay()) {
                    0L -> "today"
                    1L -> "yesterday"
                    in 2L..6L -> "$days days ago"
                    else -> day.label()
                }
                chip("Cooked $whenCooked") { Icon(Icons.Default.Check, null, Modifier.size(14.dp)) }
            }
            recipe.tags.forEach { label ->
                chip(label) { Text("#", style = MaterialTheme.typography.labelSmall, modifier = Modifier.clearAndSetSemantics { }) }
            }
        }
    }
    if (state.serverName != null) SavedCopyNotice(kitchen.serverUpdates, state, kitchen.communityConfig, recipe.id)
    if (state.copies.isNotEmpty()) SavedCopyNotice(kitchen.updates, state, kitchen.communityConfig, recipe.id)
}

@Composable
private fun RecipeReadiness(recipe: Recipe, plan: CookingPlan, scale: Double, kitchen: Kitchen, state: KitchenState) {
    val busy = state.busy
    val shop = recipeShoppingAction(recipe, scale, plan, kitchen, state.selected)
    val colors = MaterialTheme.colorScheme
    val total = recipe.ingredients.size
    val have = total - plan.missing.size
    Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TrailingDetailRow(leading = {
                RecipeSectionTitle("From your pantry", R.drawable.pantry)
            }, trailing = {
                if (total > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (plan.ready) Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp), tint = colors.primary)
                    Text(plan.label, style = MaterialTheme.typography.labelLarge, color = if (plan.ready) colors.primary else colors.onSurface)
                }
            })
            if (total == 0) Text("Add ingredients to see what you have.")
            else {
                LinearProgressIndicator({ have.toFloat() / total }, Modifier.fillMaxWidth().height(10.dp),
                    color = if (plan.missing.isEmpty()) colors.primary else insightOrange(),
                    trackColor = colors.onSurface.copy(alpha = .12f))
                Text(when {
                    plan.ready -> "You have everything for this recipe."
                    plan.missing.isEmpty() -> "Check the amounts before you cook."
                    else -> "You have $have of $total ingredients."
                }, style = MaterialTheme.typography.bodyMedium)
                plan.checks.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (plan.missing.isNotEmpty()) OutlinedButton(onClick = shop, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Add missing to shopping", textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun RecipeSectionTitle(title: String, icon: Int? = null) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = tint)
        else Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(16.dp), tint = tint)
        Text(title, Modifier.semantics { heading() }, color = tint, style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RecipeDirections(recipe: Recipe, plan: CookingPlan, portions: Int, scale: Double, change: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    TrailingDetailRow(minimumLeadingWidth = 116.dp, leading = { RecipeSectionTitle("Ingredients") }, trailing = {
        if (recipe.ingredients.isNotEmpty()) {
            val count = if (recipe.servings == null) "$portions× recipe" else if (portions == 1) "1 serving" else "$portions servings"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(count, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                Row(Modifier.background(colors.surfaceContainerHigh, CircleShape), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ change(portions - 1) }, enabled = portions > 1,
                        modifier = Modifier.semantics { contentDescription = "Decrease portions" }) {
                        Text("−", style = MaterialTheme.typography.labelLarge)
                    }
                    VerticalDivider(Modifier.height(18.dp))
                    IconButton({ change(portions + 1) }, enabled = portions < maxOf(48, recipe.servings ?: 1),
                        modifier = Modifier.semantics { contentDescription = "Increase portions" }) {
                        Text("+", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    })
    Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            if (recipe.ingredients.isEmpty()) Text("No ingredients yet.", Modifier.padding(vertical = 10.dp))
            val missing = plan.missing.associateBy { it.id }
            recipe.ingredients.forEachIndexed { index, line ->
                val short = missing[line.id]
                val amount = Units.amount(line.quantity?.times(scale), line.unit)
                Row(Modifier.fillMaxWidth().padding(vertical = 11.dp).semantics(mergeDescendants = true) { },
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    Icon(if (short == null) Icons.Default.CheckCircle else Icons.Default.ShoppingCart,
                        if (short == null) "No shortage" else "Missing", Modifier.size(20.dp),
                        tint = if (short == null) colors.primary else insightOrange())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TrailingDetailRow(leading = { Text(line.name) }, trailing = {
                            if (amount.isNotBlank()) Text(amount, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        })
                        if (line.note.isNotBlank()) Text(line.note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        if (short != null) {
                            val need = if (short.quantity == line.quantity?.times(scale)) "Missing from pantry"
                                else "Need · " + Units.amount(short.quantity, short.unit)
                            Text(need, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        if (line.mappingLabel.isNotBlank()) Text("Pantry · ${line.mappingLabel}",
                            style = MaterialTheme.typography.bodySmall, color = colors.primary)
                    }
                }
                if (index < recipe.ingredients.lastIndex) HorizontalDivider(color = colors.outlineVariant)
            }
        }
    }
    RecipeSectionTitle("Steps")
    if (recipe.steps.isEmpty()) Text("No steps yet.")
    recipe.steps.forEachIndexed { i, step ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.background(colors.primaryContainer, CircleShape).sizeIn(minWidth = 30.dp, minHeight = 30.dp)
                .padding(4.dp), contentAlignment = Alignment.Center) {
                Text("${i + 1}", color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge)
            }
            Text(step.text, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecipeExtras(recipe: Recipe, state: KitchenState) {
    val context = LocalContext.current
    RecipeNutritionCard(recipe, state.items)
    if (recipe.notes.isNotBlank()) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Notes", Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold)
                Text(recipe.notes, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (recipe.sourceURL.isNotBlank()) {
        val url = remember(recipe.sourceURL) { RecipeWeb.link(recipe.sourceURL) }
        SectionTitle("Source")
        if (url == null) Text(recipe.sourceURL) else TextButton({
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, recipe.sourceURL.trim().toUri())
                    .addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "No browser available", Toast.LENGTH_SHORT).show()
            }
        }) { Text(url.host) }
    }
}

@Composable
internal fun recipeShoppingAction(recipe: Recipe, scale: Double, plan: CookingPlan, kitchen: Kitchen, scope: String): () -> Unit {
    val context = LocalContext.current
    return {
        kitchen.applyPlan(scope, recipe, scale, plan) { count ->
            val message = when (count) {
                0 -> "Already on your list"
                1 -> "Updated 1 shopping item"
                else -> "Updated $count shopping items"
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
internal fun recipeCookingAction(recipe: Recipe, scale: Double, state: KitchenState, kitchen: Kitchen): (() -> Unit)? {
    val start = cookStarter(state, kitchen)
    if (!state.canStartCook(recipe)) return null
    return { start(recipe, scale, null) }
}

@Composable
private fun CookingAction(recipe: Recipe, scale: Double, state: KitchenState, kitchen: Kitchen) {
    val start = recipeCookingAction(recipe, scale, state, kitchen)
    val resume = state.session?.recipeId == recipe.id
    Button(onClick = { start?.invoke() }, enabled = start != null,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp).heightIn(min = 52.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Icon(painterResource(R.drawable.cook), null, Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (resume) "Resume cooking" else "Start cooking", fontWeight = FontWeight.Bold)
    }
}
