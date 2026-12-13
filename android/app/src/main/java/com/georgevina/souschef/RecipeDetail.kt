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
import androidx.compose.ui.text.font.FontFamily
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
    var deleting by rememberSaveable(recipe.id) { mutableStateOf(false) }
    var publishing by rememberSaveable(recipe.id) { mutableStateOf(false) }
    var planning by rememberSaveable(recipe.id) { mutableStateOf(false) }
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
                        expand = if (embedded && !expanded) ({ expanded = true }) else null)
                }
                val intro: @Composable () -> Unit = {
                    RecipeHeader(recipe, state, kitchen, layout)
                    RecipeReadiness(recipe, plan, scale, kitchen, state.busy) { planning = true }
                }
                val directions: @Composable () -> Unit = {
                    RecipeDirections(recipe, plan, portions, scale) { portions = it }
                }
                val extra: @Composable () -> Unit = {
                    RecipeExtras(recipe, state, { publishing = true }, { deleting = true })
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
    if (deleting) ConfirmRemoval("Delete ${recipe.title}?", "Delete", { deleting = false }) {
        deleting = false
        kitchen.removeRecipe(recipe, close)
    }
}

@Composable
private fun Modifier.recipeScroll() = fillMaxWidth().verticalScroll(rememberScrollState())
    .padding(horizontal = 18.dp, vertical = 12.dp)

@Composable
private fun DetailToolbar(recipe: Recipe, state: KitchenState, kitchen: Kitchen, back: () -> Unit,
                          edit: () -> Unit, expand: (() -> Unit)?) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to recipes") }
        Spacer(Modifier.weight(1f))
        if (expand != null) IconButton(expand) { Icon(painterResource(R.drawable.expand_recipe), "Expand recipe") }
        Favorite(recipe, !state.busy) { kitchen.saveRecipe(it) }
        IconButton({
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, recipe.title).putExtra(Intent.EXTRA_TEXT, recipe.shareText())
            context.startActivity(Intent.createChooser(send, recipe.title))
        }) { Icon(Icons.Default.Share, "Share recipe") }
        TextButton(edit, enabled = !state.busy) { Text("Edit") }
    }
}

@Composable
private fun RecipeHeader(recipe: Recipe, state: KitchenState, kitchen: Kitchen, layout: CookLayout) {
    val colors = MaterialTheme.colorScheme
    val heading: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(recipe.title, Modifier.semantics { heading() }, fontFamily = FontFamily.Serif,
                style = if (largeText()) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold)
            if (recipe.summary.isNotBlank()) Text(recipe.summary, color = colors.onSurfaceVariant)
            if (recipe.communityAuthor.isNotBlank()) Text("Shared by " + recipe.communityAuthor,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (recipe.photo != null && layout == CookLayout.Stacked) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RecipeImage(recipe, Modifier.size(200.dp).clip(RoundedCornerShape(22.dp)), 1200)
            Box(Modifier.weight(1f)) { heading() }
        }
    } else {
        if (recipe.photo != null) RecipeImage(recipe, Modifier.fillMaxWidth()
            .height(if (layout == CookLayout.Single && !largeText()) 240.dp else 180.dp)
            .clip(RoundedCornerShape(22.dp)), 1600)
        heading()
    }
    if (state.error) Text("Couldn’t update recipe. Try again.", color = colors.error)
    val labels = buildList {
        recipe.totalTimeMinutes?.let { add("$it min") }
        recipe.servings?.let { add("Serves $it") }
        recipe.caloriesKcal?.let { add("${it.toInt()} kcal") }
        recipe.lastCookedAt?.let { add("Cooked " + Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().label()) }
        addAll(recipe.tags)
    }
    if (labels.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (label in labels) Text(label, Modifier.background(colors.secondaryContainer, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge,
            color = colors.onSecondaryContainer)
    }
    if (state.serverName != null) SavedCopyNotice(kitchen.serverUpdates, state, kitchen.communityConfig, recipe.id)
    if (state.copies.isNotEmpty()) SavedCopyNotice(kitchen.updates, state, kitchen.communityConfig, recipe.id)
    RecipeChatButton(recipe, state.selected)
}

@Composable
private fun RecipeReadiness(recipe: Recipe, plan: CookingPlan, scale: Double, kitchen: Kitchen, busy: Boolean,
                            schedule: () -> Unit) {
    val shop = recipeShoppingAction(recipe, scale, plan, kitchen)
    val colors = MaterialTheme.colorScheme
    val total = recipe.ingredients.size
    val have = total - plan.missing.size
    Surface(color = colors.primaryContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TrailingDetailRow(leading = {
                Text("From your pantry", Modifier.semantics { heading() }, fontWeight = FontWeight.Bold)
            }, trailing = {
                if (total > 0) Text(plan.label, style = MaterialTheme.typography.labelLarge)
            })
            if (total == 0) Text("Add ingredients to see what you have.")
            else {
                LinearProgressIndicator({ have.toFloat() / total }, Modifier.fillMaxWidth(),
                    color = if (plan.missing.isEmpty()) colors.primary else insightOrange(),
                    trackColor = colors.onPrimaryContainer.copy(alpha = .12f))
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
            TextButton(schedule, Modifier.fillMaxWidth(), enabled = !busy) { Text("Add to meal plan") }
        }
    }
}

@Composable
private fun RecipeDirections(recipe: Recipe, plan: CookingPlan, portions: Int, scale: Double, change: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    SectionTitle("Ingredients")
    if (recipe.ingredients.isEmpty()) Text("No ingredients yet.")
    else {
        val count = if (recipe.servings == null) "$portions× recipe" else if (portions == 1) "1 serving" else "$portions servings"
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedIconButton({ change(portions - 1) }, enabled = portions > 1,
                modifier = Modifier.semantics { contentDescription = "Decrease portions" }) {
                Text("−", style = MaterialTheme.typography.labelLarge)
            }
            Text(count, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            OutlinedIconButton({ change(portions + 1) }, enabled = portions < maxOf(48, recipe.servings ?: 1),
                modifier = Modifier.semantics { contentDescription = "Increase portions" }) {
                Text("+", style = MaterialTheme.typography.labelLarge)
            }
        }
        val missing = plan.missing.associateBy { it.id }
        recipe.ingredients.forEachIndexed { index, line ->
            val short = missing[line.id]
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Icon(if (short == null) Icons.Default.CheckCircle else Icons.Default.ShoppingCart,
                    if (short == null) "No shortage" else "Missing", Modifier.size(22.dp),
                    tint = if (short == null) colors.primary else insightOrange())
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(line.line(scale))
                    if (short != null) {
                        val need = if (short.quantity == line.quantity?.times(scale)) "Missing from pantry"
                            else "Need · " + Units.amount(short.quantity, short.unit)
                        Text(need, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (line.mappingLabel.isNotBlank()) Text("Pantry · ${line.mappingLabel}",
                        style = MaterialTheme.typography.bodySmall, color = colors.primary)
                }
            }
            if (index < recipe.ingredients.lastIndex) HorizontalDivider()
        }
    }
    SectionTitle("Steps")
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
private fun RecipeExtras(recipe: Recipe, state: KitchenState, publish: () -> Unit, remove: () -> Unit) {
    val context = LocalContext.current
    RecipeNutritionCard(recipe, state.items)
    if (recipe.notes.isNotBlank()) { SectionTitle("Notes"); Text(recipe.notes) }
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
    TextButton(publish, enabled = !state.busy) { Text("Publish to community") }
    TextButton(remove, enabled = !state.busy) { Text("Delete recipe", color = MaterialTheme.colorScheme.error) }
}

@Composable
internal fun recipeShoppingAction(recipe: Recipe, scale: Double, plan: CookingPlan, kitchen: Kitchen): () -> Unit {
    val context = LocalContext.current
    return {
        kitchen.applyPlan(recipe, scale, plan, cook = false, addMissing = true) { count ->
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
    val session = state.session
    val resume = session?.recipeId == recipe.id
    var replace by rememberSaveable(recipe.id, session?.recipeId) { mutableStateOf(false) }
    fun start() = kitchen.session(CookSession(recipe.id, scale))
    if (state.busy || (!resume && state.serverCook != ServerCookState.None)) return null
    if (replace) ConfirmRemoval("End the current cook and start ${recipe.title}?", "Start over", { replace = false }) {
        replace = false
        start()
    }
    return {
        when {
            resume -> kitchen.session(requireNotNull(session).copy(showing = true))
            session?.keep == true -> replace = true
            else -> start()
        }
    }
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
