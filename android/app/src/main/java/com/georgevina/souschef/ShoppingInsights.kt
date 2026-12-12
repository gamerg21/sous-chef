package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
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
                              aisle: String?, split: Boolean, close: () -> Unit, filter: (String) -> Unit) {
    val start = MealPlanner.start(today)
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
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("At a glance") }
                if (!split) TextButton(close) { Text("Done") }
            }
        }
        item {
            val aisles = if (list.aisles.size == 1) "1 aisle" else "${list.aisles.size} aisles"
            InfoPanel("${list.open.size} left to shop", "${list.cart.size} in the cart · $aisles")
        }
        if (list.open.isNotEmpty()) item {
            Surface(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    SectionTitle("By aisle")
                    val most = list.aisles.values.maxOf { it.size }
                    list.aisles.forEach { (name, rows) ->
                        FilterChip(aisle == name, { filter(name) }, label = { Text("$name · ${rows.size}") })
                        LinearProgressIndicator(progress = { rows.size.toFloat() / most }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("This week’s meals")
                    Text("${week.count} to cook · ${list.open.count { it.source == "meal-plan" }} items on the list")
                    when {
                        week.count == 0 -> Text("Plan meals in Cook to shop for them here.")
                        remaining == 0 -> Text("Your list covers the week.")
                        else -> Button({ kitchen.shopWeek(start) }, enabled = !state.busy) {
                            Text("Add $remaining missing for the week")
                        }
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("This list unlocks")
                    val recipes = unlocked
                    if (recipes == null) LinearProgressIndicator() else {
                        Text("${recipes.size} more recipe" + (if (recipes.size == 1) "" else "s") + " to cook")
                        recipes.take(4).forEach { recipe ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                KitchenPhoto(recipe.photo, 200, Modifier.size(38.dp))
                                Text(recipe.title, Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
