package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ShoppingInsights(list: ShoppingList, state: KitchenState, kitchen: Kitchen, today: LocalDate,
                              aisle: String?, layout: CookLayout, close: () -> Unit, filter: (String) -> Unit) {
    val start = MealPlanner.start(today)
    val context = LocalContext.current
    val week = remember(start, state.items, state.meals, state.recipes) { kitchen.week(start, state) }
    val gap = remember(week, list) { MealPlanner.gap(week.missing, list.all, requireNotNull(state.placement)) }
    val remaining = gap.needs - gap.covered
    val unlocked by produceState<List<Recipe>?>(null, list, state.recipes, state.items) {
        value = withContext(Dispatchers.Default) {
            val stocked = state.items.map {
                if (!it.shopping) it else it.copy(shopping = false, checked = false, unit = it.unit.ifBlank { "each" })
            }
            state.recipes.filter {
                state.plans[it.id]?.missing?.isNotEmpty() == true && kitchen.preview(it, 1.0, stocked).missing.isEmpty()
            }.sortedBy { it.title }
        }
    }
    GlanceCards(layout, close, first = {
        InsightCard {
            val done = list.cart.size
            val total = list.all.size
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(68.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    val color = MaterialTheme.colorScheme.primary
                    CircularProgressIndicator(progress = { done.toFloat() / total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxSize(), strokeWidth = 8.dp, trackColor = color.copy(alpha = 0.15f))
                    Icon(if (done == total && total > 0) Icons.Default.Check else Icons.Default.ShoppingCart,
                        null, tint = color)
                }
                Metric(done, "of $total in the cart")
            }
            Text(when {
                total == 0 -> "Your list is empty."
                done == total -> "Everything’s in the cart. Put it away when you’re home."
                else -> "${total - done} still to find."
            }, style = MaterialTheme.typography.bodyMedium)
        }
        if (list.open.isNotEmpty()) InsightCard {
            ToggleTitle("By aisle", false)
            val most = list.aisles.values.maxOf { it.size }
            list.aisles.forEach { (name, rows) ->
                FilterChip(aisle == name, { filter(name) }, label = { Text("$name · ${rows.size}") })
                LinearProgressIndicator(progress = { rows.size.toFloat() / most },
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics {})
            }
        }
    }, second = {
        InsightCard {
            ToggleTitle("This week’s meals", false)
            val planned = list.open.count { it.source == "meal-plan" }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) { Metric(week.count, if (week.count == 1) "meal to cook" else "meals to cook") }
                Box(Modifier.weight(1f)) { Metric(planned, if (planned == 1) "item for them" else "items for them") }
            }
            when {
                week.count == 0 -> Text("Plan meals in Cook to shop for them here.")
                remaining == 0 -> Text(if (gap.needs == 0) "Your list covers the week."
                    else "Everything for the week is on your list.")
                else -> Button({
                    kitchen.shopWeek(start) { count ->
                        val text = if (count == 1) "Updated 1 shopping item" else "Updated $count shopping items"
                        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }, enabled = !state.busy) { Text("Add $remaining missing for the week") }
            }
        }
        InsightCard {
            ToggleTitle("This list unlocks", false)
            val recipes = unlocked
            if (recipes == null) LinearProgressIndicator() else {
                Metric(recipes.size, if (recipes.size == 1) "more recipe to cook" else "more recipes to cook")
                recipes.take(4).forEach { recipe ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RecipeThumbnail(recipe)
                        Text(recipe.title, Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    })
}
