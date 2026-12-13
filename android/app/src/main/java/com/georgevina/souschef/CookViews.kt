package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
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
internal fun CookList(state: KitchenState, kitchen: Kitchen, now: java.time.LocalDateTime, days: Int, soonOnly: Boolean, setSoon: (Boolean) -> Unit,
                      plan: (() -> Unit)?,
                      drag: PlanDrag?, cook: (PlannedMeal) -> Unit, open: (Recipe) -> Unit) {
    val today = now.toLocalDate()
    val ranked = remember(state.recipes, state.items, today, days) {
        state.rankedRecipes(today, days)
    }
    val usingUp = remember(ranked) { ranked.rankForUsingUp() }
    val stocked = ranked.filter { it.plan.missing.isEmpty() }
    val needsCheck = stocked.count { it.plan.checks.isNotEmpty() }
    val sections = if (soonOnly) listOf("Uses food that expires soon" to usingUp) else listOf(
        (if (needsCheck > 0) "In your pantry" else "Ready now") to stocked,
        "Almost there" to ranked.filter { it.plan.missing.size in 1..2 },
        "Needs a shop" to ranked.filter { it.plan.missing.size > 2 })
    val tonight = remember(state.meals, now) { MealPlanner.tonight(state.meals, now) }
    val next = state.recipes.find { it.id == tonight?.recipeId }
    val planned = tonight != null && next != null
    val planFirst = planned && largeText()
    val scroll = rememberLazyListState()
    val swipes = rememberRowSwipes(scroll, state.selected, ranked, soonOnly, state.busy, state.session, drag?.active)
    LazyColumn(Modifier.testTag("cookList"), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)) {
        fun summary() {
            if (ranked.isNotEmpty()) item("summary") {
                CookSummary(now.hour, stocked.size, needsCheck, usingUp.size, soonOnly, setSoon)
            }
        }
        // Keep the planned meal reachable without scrolling past an enlarged hero.
        if (!planFirst) summary()
        if (plan != null || planned) item("plan") {
            Surface(shape = RoundedCornerShape(20.dp)) {
                Column {
                    if (next != null && tonight != null) {
                        Surface(onClick = { open(next) }) {
                            TrailingDetailRow(Modifier.padding(12.dp), minimumLeadingWidth = 162.dp, leading = {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    RecipeImage(next, Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)), 200)
                                    Column {
                                        Text("Planned · ${tonight.slot.name}", style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary)
                                        Text(next.title, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }, trailing = {
                                Button({ cook(tonight) }, enabled = state.canStartCook(next, tonight),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                                    Icon(painterResource(R.drawable.cook), null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Cook meal")
                                }
                            })
                        }
                    }
                    if (plan != null) {
                        if (planned) HorizontalDivider(Modifier.padding(start = 16.dp))
                        Surface(onClick = plan) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.DateRange, null, tint = MaterialTheme.colorScheme.primary)
                                Text("This week’s plan", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        if (planFirst) summary()
        if (ranked.isEmpty()) item {
            InfoPanel("Nothing to cook yet", "Add ingredients to a recipe and stock your pantry to see what you can make.")
        } else if (soonOnly && usingUp.isEmpty()) item {
            InfoPanel("Nothing to use up",
                "None of your recipes use food that expires in the next $days ${if (days == 1) "day" else "days"}.")
        }
        for ((title, rows) in sections) {
            if (rows.isNotEmpty()) item { SectionTitle(title) }
            items(rows, key = { it.recipe.id }) { row ->
                CookSuggestion(row, state, kitchen, today, drag, swipes, open)
            }
        }
    }
}

@Composable
private fun CookSummary(hour: Int, ready: Int, needsCheck: Int, usingUp: Int, soonOnly: Boolean, setSoon: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val meal = when (hour) {
        in 5..10 -> "This morning"
        in 11..15 -> "This afternoon"
        else -> "Tonight"
    }
    Surface(shape = RoundedCornerShape(22.dp), color = colors.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(R.drawable.suggest), null, Modifier.size(17.dp))
                Text(meal, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
            val count = if (ready == 1) "1 recipe" else "$ready recipes"
            Text(when {
                ready == 0 -> "Nothing’s fully stocked yet"
                needsCheck > 0 -> "You have the ingredients for $count"
                else -> "You can cook $count right now"
            }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            AmountCheckNotice(needsCheck)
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
                           today: LocalDate, drag: PlanDrag?, swipes: RowSwipes, open: (Recipe) -> Unit) {
    val recipe = row.recipe
    val start = recipeCookingAction(recipe, 1.0, state, kitchen)
    val shop = if (row.plan.missing.isEmpty() || state.busy) null
        else recipeShoppingAction(recipe, 1.0, row.plan, kitchen, state.selected)
    val resume = state.session?.recipeId == recipe.id
    val label = if (resume) "Resume cooking" else "Cook"
    val missing = row.plan.missing
    val shortage = if (missing.isEmpty()) null else missing.take(3).joinToString(
        prefix = "Need ", postfix = if (missing.size > 3) "…" else "") { it.name }
    SwipeActions(swipes, recipe.id, recipe.title, !state.busy,
        leading = listOfNotNull(start?.let { cookAction(recipe.title, it, resume) }),
        trailing = listOfNotNull(shop?.let { shoppingAction("Add to list", "Add missing for ${recipe.title}", it) }),
        summaryContent = { showIcon ->
            val status = shortage ?: "Check amounts".takeIf { row.plan.checks.isNotEmpty() }
            SwipeRecipeSummary(recipe, recipe.title, status ?: row.soon.takeIf { it.isNotEmpty() }?.let {
                row.expirySummary(today)
            }, showIcon)
        }) {
        Surface(onClick = { open(recipe) }, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()
            .planSource(drag, PlanSource.Recipe(recipe.id)).testTag("planRecipe-${recipe.id}").semantics {
                customActions = buildList {
                    if (start != null) add(CustomAccessibilityAction(label) { start(); true })
                    if (shop != null) add(CustomAccessibilityAction("Add missing to shopping") { shop(); true })
                }
            }) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RecipeImage(recipe, Modifier.size(58.dp).clip(RoundedCornerShape(14.dp)), 200)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = if (largeText()) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    if (shortage != null) {
                        Text(shortage,
                            color = insightOrange(), style = MaterialTheme.typography.bodySmall)
                    } else recipe.totalTimeMinutes?.let { minutes ->
                        CookCaption(R.drawable.timer, "$minutes min", MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (row.plan.checks.isNotEmpty()) Text("Check amounts", color = insightOrange(),
                        style = MaterialTheme.typography.labelLarge)
                    if (row.soon.isNotEmpty()) CookCaption(R.drawable.food_clock, row.expirySummary(today),
                        if (requireNotNull(row.soon.first().expires) <= today) MaterialTheme.colorScheme.error
                            else insightOrange())
                }
                if (!largeText()) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CookCaption(icon: Int, text: String, tint: androidx.compose.ui.graphics.Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(painterResource(icon), null, Modifier.size(15.dp), tint = tint)
        Text(text, color = tint, style = MaterialTheme.typography.bodySmall)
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
