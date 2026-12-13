package com.georgevina.souschef

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ShoppingInsights(list: ShoppingList, state: KitchenState, kitchen: Kitchen, today: LocalDate,
                              aisle: String?, layout: CookLayout, selecting: Boolean,
                              close: () -> Unit, filter: (String) -> Unit) {
    val start = MealPlanner.start(today)
    val shop = weekShoppingAction(kitchen, state.selected, start)
    val week = rememberPlanWeek(start, state, kitchen)
    // Drop the last snapshot's titles immediately, including during a household switch.
    val unlocked = remember(state.selected, state.items, state.recipes, state.plans) {
        mutableStateOf<List<ShoppingUnlock>?>(null)
    }
    LaunchedEffect(unlocked) {
        unlocked.value = withContext(Dispatchers.Default) {
            state.unlockedByShopping { recipe, bought -> kitchen.preview(recipe, 1.0, bought) }
        }
    }
    GlanceCards(layout, close, first = {
        TripCard(list.cart.size, list.all.size)
        if (list.open.isNotEmpty()) InsightCard {
            TrailingDetailRow(minimumLeadingWidth = 110.dp, leading = {
                ShoppingHeading("By aisle") { Icon(painterResource(R.drawable.glance), null) }
            }, trailing = {
                if (aisle != null) TextButton({ filter(aisle) }, Modifier.testTag("aislesShowAll"),
                    enabled = !selecting) { Text("Show all") }
            })
            val most = list.aisles.values.maxOf { it.size }
            Column {
                list.aisles.forEach { (name, rows) ->
                    AisleRow(name, rows.size, most, aisle == name, !selecting) { filter(name) }
                }
            }
        }
    }, second = {
        ShoppingWeek(week, list.open.count { it.source == "meal-plan" }, !state.busy, shop)
        InsightCard {
            ShoppingHeading("This list unlocks") { Icon(painterResource(R.drawable.recipes), null) }
            val recipes = unlocked.value
            if (recipes == null) LinearProgressIndicator() else {
                TripNumber(recipes.size, if (recipes.size == 1) "more recipe to cook" else "more recipes to cook")
                recipes.take(4).forEach { (recipe, checkAmounts) ->
                    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                        RecipeThumbnail(recipe)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(recipe.title, maxLines = 3,
                                style = MaterialTheme.typography.titleSmall, overflow = TextOverflow.Ellipsis)
                            if (checkAmounts) Text("Check amounts", style = MaterialTheme.typography.bodySmall,
                                color = insightOrange())
                        }
                    }
                }
            }
        }
    })
}

@Composable
private fun ShoppingHeading(label: String, icon: @Composable () -> Unit) {
    Row(Modifier.semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
            Box(Modifier.size(20.dp)) { icon() }
        }
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripNumber(value: Int, caption: String) {
    FlowRow(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(value.toString(), Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(caption, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun TripCard(done: Int, total: Int) {
    val fraction by animateFloatAsState(done.toFloat() / total.coerceAtLeast(1), label = "Cart progress")
    @Composable fun ring() {
        Box(Modifier.size(76.dp).testTag("tripRing").clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            val color = MaterialTheme.colorScheme.primary
            CircularProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxSize(),
                strokeWidth = 9.dp, trackColor = color.copy(alpha = .15f))
            Icon(if (done == total && total > 0) Icons.Default.Check else Icons.Default.ShoppingCart,
                null, tint = color)
        }
    }
    @Composable fun tally() {
        Column {
            TripNumber(done, "of $total in the cart")
            Text(when {
                total == 0 -> "Your list is empty."
                done == total -> "Everything’s in the cart. Put it away when you’re home."
                else -> "${total - done} still to find."
            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    InsightCard {
        if (largeText()) {
            ring()
            tally()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ring()
            tally()
        }
    }
}

@Composable
private fun AisleRow(name: String, count: Int, most: Int, active: Boolean, enabled: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.primary else colors.onSurface.copy(alpha = .38f)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
        .clickable(enabled, role = Role.Button, onClickLabel = if (active) "Show all aisles" else "Show only $name", onClick = choose)
        .semantics {
            selected = active
            contentDescription = "$name, $count " + if (count == 1) "item" else "items"
        }.heightIn(min = 52.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(32.dp).background(if (active) tint else colors.primaryContainer, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(remember(name) { categorySymbol(name) }), null, Modifier.size(19.dp),
                tint = if (active) colors.onPrimary else tint)
        }
        Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) colors.onSurface else tint)
                Text(count.toString(), color = if (enabled) colors.onSurfaceVariant else tint,
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"))
            }
            Box(Modifier.fillMaxWidth()) {
                Spacer(Modifier.widthIn(min = 6.dp).fillMaxWidth(count.toFloat() / most).height(5.dp)
                    .background(if (active) tint else tint.copy(alpha = .55f), CircleShape))
            }
        }
    }
}

@Composable
private fun ShoppingWeek(week: PlanWeek, plannedItems: Int, ready: Boolean, shop: () -> Unit) {
    val remaining = week.gap.remaining
    val meals = week.open
    val missingRecipe = meals > week.needs.count
    InsightCard {
        ShoppingHeading("This week’s meals") { Icon(Icons.Default.DateRange, null) }
        TilePair(first = { modifier ->
            Box(modifier.semantics(mergeDescendants = true) {}) {
                Metric(meals, if (meals == 1) "meal to cook" else "meals to cook")
            }
        }, second = { modifier ->
            Box(modifier.semantics(mergeDescendants = true) {}) {
                Metric(plannedItems, if (plannedItems == 1) "item for them" else "items for them")
            }
        })
        if (missingRecipe) Text("Some planned recipes are unavailable. Check the plan before shopping.")
        WeekChecks(week)
        when {
            remaining > 0 -> Button(shop, Modifier.fillMaxWidth(), enabled = ready) {
                Text("Add $remaining missing for the week")
            }
            meals == 0 -> Text("Plan meals in Cook to shop for them here.")
            !missingRecipe && week.needs.checks.isEmpty() -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                Text(if (week.gap.needs == 0) "Your list covers the week." else "Everything for the week is on your list.")
            }
        }
    }
}
