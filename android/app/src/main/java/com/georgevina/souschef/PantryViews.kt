package com.georgevina.souschef

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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

@Composable
internal fun PantryControls(foods: List<Food>, today: LocalDate, tally: String?, settings: PantrySettings,
                            place: Place?, soon: Boolean, filter: (Place?, Boolean) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val count = foods.count { it.useSoon(today, settings.days) }
        FilterChip(soon, { filter(null, !soon) }, { Text("Use soon · $count") })
        Spacer(Modifier.weight(1f))
        Box {
            TextButton({ menu = true }) { Text("Sort & dates") }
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
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(!soon && place == null, { filter(null, false) }, { Text("All") })
        Place.entries.forEach { where ->
            val count = foods.count { it.place == where && !it.out }
            FilterChip(place == where, { filter(where.takeUnless { it == place }, false) },
                { Text("${where.name} · $count") })
        }
    }
    if (tally != null) Text(tally, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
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
internal fun StockActions(food: Food, today: LocalDate, ready: Boolean, kitchen: Kitchen) {
    var menu by remember { mutableStateOf(false) }
    var ask by rememberSaveable(food.id) { mutableStateOf(false) }
    val step = if (normalizeName(food.unit) in setOf("g", "ml")) "50" else "1"
    Box {
        IconButton({ menu = true }, enabled = ready) {
            Icon(Icons.Default.MoreVert, "Adjust ${food.name}")
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Add $step ${food.unit}") }, {
                menu = false
                kitchen.save(food.adjust(true))
            })
            if (!food.out) DropdownMenuItem({ Text("Use $step ${food.unit}") }, {
                menu = false
                val next = food.adjust(false)
                if (next.out && food.past(today)) ask = true else kitchen.save(next)
            })
            if (food.past(today)) {
                listOf(false, true).forEach { wasted ->
                    DropdownMenuItem({ Text(if (wasted) "Thrown away" else "Used") }, {
                        menu = false
                        kitchen.save(food.copy(quantity = java.math.BigDecimal.ZERO), wasted)
                    })
                }
            }
            DropdownMenuItem({ Text("Copy to shopping list") }, {
                menu = false
                kitchen.save(food.asPurchase())
            })
        }
    }
    if (ask) OutcomePrompt(food.name, { ask = false }) {
        ask = false
        kitchen.save(food.adjust(false), it)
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
