package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun CookList(state: KitchenState, kitchen: Kitchen, today: LocalDate, days: Int, soonOnly: Boolean, setSoon: (Boolean) -> Unit,
                      plan: (() -> Unit)?,
                      drag: PlanDrag?, cook: (PlannedMeal) -> Unit, open: (Recipe) -> Unit) {
    val ranked = remember(state.recipes, state.items, today, days) {
        state.rankedRecipes(today, days)
    }
    val usingUp = remember(ranked) { ranked.rankForUsingUp() }
    val sections = if (soonOnly) listOf("Uses food that expires soon" to usingUp) else listOf(
        "Ready now" to ranked.filter { it.plan.missing.isEmpty() },
        "Almost there" to ranked.filter { it.plan.missing.size in 1..2 },
        "Needs a shop" to ranked.filter { it.plan.missing.size > 2 })
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            val tonight = MealPlanner.tonight(state.meals, java.time.LocalDateTime.now())
            val next = state.recipes.find { it.id == tonight?.recipeId }
            if (plan != null) OutlinedButton(plan, Modifier.fillMaxWidth()) { Text("Meal plan") }
            if (next != null && tonight != null) {
                Surface(onClick = { open(next) }, shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer) {
                    TrailingDetailRow(Modifier.padding(12.dp), minimumLeadingWidth = 162.dp, leading = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RecipeThumbnail(next)
                            Column {
                                Text("Today · ${tonight.slot.name}", style = MaterialTheme.typography.labelMedium)
                                Text(next.title, fontWeight = FontWeight.Bold)
                            }
                        }
                    }, trailing = {
                        Button({ cook(tonight) }, enabled = !state.busy) { Text("Cook meal") }
                    })
                }
            }
        }
        if (ranked.isEmpty()) item {
            InfoPanel("Nothing to cook yet", "Add ingredients to a recipe and stock your pantry to see what you can make.")
        } else item {
            CookSummary(ranked.count { it.plan.missing.isEmpty() }, usingUp.size, soonOnly, setSoon)
            if (soonOnly && usingUp.isEmpty()) InfoPanel("Nothing to use up",
                "None of your recipes use food that expires in the next $days ${if (days == 1) "day" else "days"}.")
        }
        for ((title, rows) in sections) {
            if (rows.isNotEmpty()) item { SectionTitle(title) }
            items(rows, key = { it.recipe.id }) { row ->
                CookSuggestion(row, state, kitchen, today, drag, open)
            }
        }
    }
}

@Composable
private fun CookSummary(ready: Int, usingUp: Int, soonOnly: Boolean, setSoon: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val meal = when (java.time.LocalTime.now().hour) {
        in 5..10 -> "This morning"
        in 11..15 -> "This afternoon"
        else -> "Tonight"
    }
    Surface(shape = RoundedCornerShape(22.dp), color = colors.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(meal, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(if (ready == 0) "Nothing’s fully stocked yet"
                else "You can cook $ready ${if (ready == 1) "recipe" else "recipes"} right now",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(if (soonOnly) "Recipes that use the most food expiring soon come first."
                else "Ranked by what’s in your pantry, with food that expires soon first.",
                style = MaterialTheme.typography.bodyMedium)
            @Composable fun choice(soon: Boolean, modifier: Modifier) {
                val selected = soonOnly == soon
                Surface(selected = selected, onClick = { setSoon(soon) }, modifier = modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) colors.surface else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (selected) colors.primary else colors.onPrimaryContainer) {
                    Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (soon) "Use it up" else "All recipes", style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                        if (soon && usingUp > 0) Text(" ($usingUp)", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (largeText()) {
                choice(false, Modifier.fillMaxWidth())
                choice(true, Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth()) {
                choice(false, Modifier.weight(1f))
                choice(true, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CookSuggestion(row: Suggestion, state: KitchenState, kitchen: Kitchen,
                           today: LocalDate, drag: PlanDrag?, open: (Recipe) -> Unit) {
    val recipe = row.recipe
    val start = recipeCookingAction(recipe, 1.0, state, kitchen)
    val shop = if (row.plan.missing.isEmpty() || state.busy) null
        else recipeShoppingAction(recipe, 1.0, row.plan, kitchen, state.selected)
    val label = if (state.session?.recipeId == recipe.id) "Resume cooking" else "Cook"
    SwipeActions(!state.busy, shop, start?.let { label }, { start?.invoke() }, trailingLabel = "Add to list") {
        Surface(onClick = { open(recipe) }, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()
            .planSource(drag, PlanSource.Recipe(recipe.id)).testTag("planRecipe-${recipe.id}").semantics {
                customActions = buildList {
                    if (start != null) add(CustomAccessibilityAction(label) { start(); true })
                    if (shop != null) add(CustomAccessibilityAction("Add missing to shopping") { shop(); true })
                }
            }) {
            Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RecipeImage(recipe, Modifier.size(58.dp).clip(RoundedCornerShape(16.dp)), 200)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull(row.plan.label, recipe.totalTimeMinutes?.let { "$it min" }).joinToString(" · "),
                        color = MaterialTheme.colorScheme.primary)
                    if (row.plan.missing.isNotEmpty()) Text("Need · " +
                        row.plan.missing.joinToString(limit = 3, truncated = "…") { it.name },
                        color = insightOrange(), style = MaterialTheme.typography.bodySmall)
                    if (row.soon.isNotEmpty()) Text(row.expirySummary(today),
                        color = if (requireNotNull(row.soon.first().expires) <= today) MaterialTheme.colorScheme.error
                            else insightOrange(), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun CheckRow(checked: Boolean, text: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox, change).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Text(text, Modifier.padding(start = 12.dp), textDecoration =
            if (checked) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
    }
}
