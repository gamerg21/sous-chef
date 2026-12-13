package com.georgevina.souschef

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal class PantrySettings(context: Context, private val reschedule: () -> Unit = {}) {
    private val prefs = context.getSharedPreferences("pantry", Context.MODE_PRIVATE)
    var sort by mutableStateOf(PantrySort.entries.find { it.name == prefs.getString("sort", "") } ?: PantrySort.Name)
        private set
    var days by mutableIntStateOf(prefs.getInt("days", 3))
        private set
    var remind by mutableStateOf(prefs.getBoolean("remind", false))
        private set
    var minute by mutableIntStateOf(prefs.getInt("minute", 540))
        private set
    fun notifications(value: Boolean) {
        remind = value
        prefs.edit { putBoolean("remind", value) }
        reschedule()
    }
    fun at(value: Int) {
        require(value in 0..1439)
        minute = value
        prefs.edit { putInt("minute", value) }
        reschedule()
    }
    fun order(value: PantrySort) {
        sort = value
        prefs.edit { putString("sort", value.name) }
    }
    fun window(value: Int) {
        days = value
        prefs.edit { putInt("days", value) }
        reschedule()
    }
}

// Follow CategoryStyle's precedence when the category and name both match.
private val pantrySymbols = listOf(
    Regex("produce|apple|banana|lettuce|tomato|onion|carrot|fruit|vegetable|herb|lemon|potato") to R.drawable.food_produce,
    Regex("dairy|milk|cheese|yogurt|butter|cream") to R.drawable.food_dairy,
    Regex("egg") to R.drawable.food_egg,
    Regex("meat|seafood|chicken|beef|pork|fish|salmon") to R.drawable.food_fish,
    Regex("frozen|\\bice\\b") to R.drawable.widget_freezer,
    Regex("bakery|bread|bagel|tortilla") to R.drawable.food_bread,
    Regex("beverage|juice|coffee|tea|soda|water|wine|beer") to R.drawable.food_cup,
    Regex("canned|can") to R.drawable.food_can,
    Regex("grain|rice|oat|flour|cereal") to R.drawable.food_grain,
    Regex("pasta|noodle|spaghetti") to R.drawable.cutlery,
    Regex("spice|seasoning|salt|pepper") to R.drawable.food_leaf,
    Regex("condiment|sauce|oil|vinegar|ketchup") to R.drawable.food_bottle,
    Regex("snack|chip|cookie|chocolate") to R.drawable.food_snack,
)

internal fun Food.pantrySymbol() = categorySymbol(category, name)

internal fun categorySymbol(category: String, name: String = ""): Int {
    val text = "$category $name".lowercase()
    return pantrySymbols.firstOrNull { it.first.containsMatchIn(text) }?.second ?: R.drawable.food_basket
}

internal val Place.symbol get() = when (this) {
    Place.Pantry -> R.drawable.pantry
    Place.Fridge -> R.drawable.widget_fridge
    Place.Freezer -> R.drawable.widget_freezer
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PantryControls(foods: List<Food>, today: LocalDate, settings: PantrySettings,
                            place: Place?, soon: Boolean, split: Boolean, searching: Boolean,
                            filter: (Place?, Boolean) -> Unit, strip: PantryStats?, seeAll: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (strip != null) {
            InsightHeading("At a glance") { Icon(painterResource(R.drawable.glance), null) }
            Spacer(Modifier.weight(1f))
            TextButton(seeAll) { Text("See all") }
        } else {
            val count = foods.count { it.useSoon(today, settings.days) }
            FilterChip(soon, { filter(null, !soon) }, { Text("Use soon · $count") })
            Spacer(Modifier.weight(1f))
        }
        Box {
            if (largeText() || strip != null) IconButton({ menu = true }) {
                Icon(painterResource(R.drawable.sort_dates), "Sort & dates")
            } else TextButton({ menu = true }) { Text("Sort & dates") }
            DropdownMenu(menu, { menu = false }) {
                Text("Sort by", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelLarge)
                PantrySort.entries.forEach { order ->
                    DropdownMenuItem({ Text(order.title) }, { settings.order(order); menu = false },
                        trailingIcon = { if (settings.sort == order) Text("✓") })
                }
                HorizontalDivider()
                Text("Use soon", Modifier.padding(16.dp), style = MaterialTheme.typography.labelLarge)
                listOf(1, 2, 3, 5, 7).forEach { days ->
                    DropdownMenuItem({ Text(if (days == 1) "1 day" else "$days days") },
                        { settings.window(days); menu = false }, trailingIcon = { if (settings.days == days) Text("✓") })
                }
            }
        }
    }
    if (strip != null) {
        PantryGlanceStrip(strip, place, soon, filter)
        return
    }
    if (searching) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(place == null && !soon, { filter(null, false) }, { Text("All") })
            Place.entries.forEach { where ->
                FilterChip(place == where, { filter(where.takeUnless { it == place }, false) }, { Text(where.name) })
            }
        }
        return
    }
    if (split) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 264.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        @Composable fun location(where: Place, modifier: Modifier) {
            val count = foods.count { it.place == where && !it.out }
            val selected = place == where
            val colors = MaterialTheme.colorScheme
            Surface(selected = selected, onClick = { filter(where.takeUnless { selected }, false) },
                modifier = modifier, shape = RoundedCornerShape(18.dp),
                color = if (selected) colors.primary else colors.primaryContainer,
                contentColor = if (selected) colors.onPrimary else colors.onPrimaryContainer) {
                val label = Modifier.clearAndSetSemantics { text = AnnotatedString("${where.name} · $count") }
                if (stack) {
                    Row(label.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(painterResource(where.symbol), null, Modifier.size(22.dp))
                        Text(where.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text("$count", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Column(label.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(painterResource(where.symbol), null, Modifier.size(22.dp),
                            tint = if (selected) colors.onPrimary else colors.primary)
                        Text("$count", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(where.name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        if (stack) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Place.entries.forEach { location(it, Modifier.fillMaxWidth()) }
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Place.entries.forEach { location(it, Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun OutcomePrompt(name: String, cancel: () -> Unit, settle: (Boolean) -> Unit) {
    AlertDialog(onDismissRequest = cancel, title = { Text("What happened to $name?") },
        text = { Text("This food is past its date. Mark it as out of stock and update this month’s tally.") },
        confirmButton = { TextButton({ settle(false) }) { Text("Used") } },
        dismissButton = {
            TextButton(cancel) { Text("Cancel") }
            TextButton({ settle(true) }) { Text("Thrown away") }
        })
}

@Composable
internal fun StockActions(scope: String, food: Food, today: LocalDate, ready: Boolean, kitchen: Kitchen, step: String,
                          menu: Boolean, show: (Boolean) -> Unit, use: () -> Unit, remove: () -> Unit) {
    Box {
        IconButton({ show(true) }, enabled = ready) {
            Icon(Icons.Default.MoreVert, "Adjust ${food.name}")
        }
        DropdownMenu(menu, { show(false) }) {
            DropdownMenuItem({ Text("Add $step ${food.unit}") }, {
                show(false)
                kitchen.adjustStock(scope, food, food.adjust(true))
            })
            if (!food.out) DropdownMenuItem({ Text("Use $step ${food.unit}") }, {
                show(false)
                use()
            })
            if (food.past(today)) {
                listOf(false, true).forEach { wasted ->
                    DropdownMenuItem({ Text(if (wasted) "Thrown away" else "Used") }, {
                        show(false)
                        kitchen.adjustStock(scope, food, food.copy(quantity = java.math.BigDecimal.ZERO), wasted)
                    })
                }
            }
            DropdownMenuItem({ Text("Add to shopping list") }, {
                show(false)
                kitchen.addToList(scope, food)
            }, leadingIcon = { Icon(painterResource(R.drawable.shopping), null) })
            DropdownMenuItem({
                Column {
                    Text("Copy to shopping list")
                    Text("Include details and notes", style = MaterialTheme.typography.bodySmall)
                }
            }, {
                show(false)
                kitchen.copyToList(scope, food)
            })
            DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, {
                show(false)
                remove()
            })
        }
    }
}

@Composable
internal fun CategoryPicker(category: String, choose: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ menu = true }) { Text(category.ifBlank { "Choose category" }) }
        DropdownMenu(menu, { menu = false }) {
            (listOf("") + categories).forEach { option ->
                DropdownMenuItem({ Text(option.ifBlank { "No category" }) }, { choose(option); menu = false },
                    trailingIcon = { if (option == category) Text("✓") })
            }
        }
    }
}
