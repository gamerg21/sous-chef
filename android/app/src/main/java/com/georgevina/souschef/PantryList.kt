package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Composable
internal fun PantryList(
    visible: List<Food>, state: KitchenState, today: LocalDate, settings: PantrySettings, kitchen: Kitchen,
    ready: Boolean, layout: CookLayout, paired: Boolean, scroll: LazyListState, query: String, search: (String) -> Unit,
    place: Place?, soon: Boolean, filter: (Place?, Boolean) -> Unit, edit: (String) -> Unit,
) {
    val split = layout != CookLayout.Single
    val searching = query.isNotBlank()
    val rows = remember(visible, query, place, soon, settings.sort, today, settings.days) {
        pantryRows(visible, query, place, soon, settings.sort, today, settings.days)
    }
    val preview = remember(rows, searching, soon, today, settings.days) {
        if (searching || soon) emptyList() else rows.expiring(today, settings.days)
    }
    val tally = if (!split && !searching && !soon && (!paired || place == null)) state.outcomes.tally(today) else null
    val swipes = remember(state.selected, ready, rows, paired, today, searching, soon) { PantrySwipes() }
    BackHandler(swipes.row != null) { swipes.close() }
    LaunchedEffect(scroll.isScrollInProgress) { if (scroll.isScrollInProgress) swipes.close() }
    fun LazyListScope.foodRows(foods: List<Food>, section: String, showPlace: Boolean) {
        val columns = if (paired) 2 else 1
        items(count = (foods.size + columns - 1) / columns, key = { "$section-${foods[it * columns].id}" }) { index ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(columns) { offset ->
                    val food = foods.getOrNull(index * columns + offset)
                    Box(Modifier.weight(1f)) {
                        // A sort or deletion can change the second cell without changing
                        // the first. Never carry its actions over to a different lot.
                        if (food != null) key(food.id) {
                            PantryRow(state.selected, food, today, ready, kitchen, section, showPlace || food.out,
                                swipes, swipe = !paired) { edit(food.id) }
                        }
                    }
                }
            }
        }
    }
    LazyColumn(Modifier.testTag("pantryList"), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)) {
        if (visible.isNotEmpty()) item(key = "controls") {
            OutlinedTextField(query, search, Modifier.fillMaxWidth().testTag("pantrySearch"),
                placeholder = { Text(if (largeText()) "Find food" else "Search your pantry") }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isEmpty()) null else {
                    { IconButton({ search("") }) { Icon(Icons.Default.Close, "Clear search") } }
                }, shape = RoundedCornerShape(18.dp))
            PantryControls(visible, today, settings, place, soon, split, searching, filter)
        }
        if (rows.isEmpty() && !state.busy) item {
            when {
                visible.isEmpty() -> {
                    InfoPanel("What’s in your kitchen?", "Add your first food to track how much you have and when to use it.")
                    Button({ edit("new") }, enabled = ready) { Text("Add an item") }
                    OutlinedButton({ edit("scan") }, enabled = ready) {
                        Icon(painterResource(R.drawable.barcode), null)
                        Text("Scan a barcode", Modifier.padding(start = 8.dp))
                    }
                }
                searching -> InfoPanel("No matches", "Try another name, brand, category or storage location.")
                soon -> {
                    val period = if (settings.days == 1) "day" else "${settings.days} days"
                    InfoPanel("Nothing to use soon", "Nothing in stock expires in the next $period.")
                }
                place != null -> InfoPanel("Nothing in the ${place.name.lowercase()}", "What you keep there shows up here.")
            }
            if (visible.isNotEmpty()) TextButton({ search(""); filter(null, false) }) { Text("Show all") }
        }
        // Separate keys keep the menu and swipe state of each appearance
        // independent. Both rows act on the same versioned food record.
        if (preview.isNotEmpty()) {
            item(key = "soon-heading") { SectionTitle("Use soon") }
            foodRows(preview, "soon", showPlace = true)
        }
        if (tally != null) item(key = "tally") {
            Text(tally, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        val groups = rows.groupBy {
            when {
                soon -> "Use soon"
                it.out -> "Out of stock"
                else -> it.place.name
            }
        }
        for ((heading, foods) in groups) {
            item(key = "heading-$heading") { SectionTitle(heading) }
            foodRows(foods, "stock", showPlace = soon)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PantryRow(scope: String, item: Food, today: LocalDate, ready: Boolean, kitchen: Kitchen,
                      section: String, showPlace: Boolean, swipes: PantrySwipes, swipe: Boolean, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    var askedVersion by rememberSaveable(item.id) { mutableStateOf<String?>(null) }
    fun askOutcome() { askedVersion = item.foodVersion(scope) }
    val step = if (normalizeName(item.unit) in setOf("g", "ml")) "50" else "1"
    fun use() {
        val next = item.adjust(false)
        if (next.out && item.past(today)) askOutcome() else kitchen.adjustStock(scope, item, next)
    }
    fun remove() {
        if (item.past(today)) askOutcome() else kitchen.delete(item, scope)
    }
    if (askedVersion != null && askedVersion == item.foodVersion(scope)) OutcomePrompt(item.name, { askedVersion = null }) { wasted ->
        askedVersion = null
        kitchen.adjustStock(scope, item, item.copy(quantity = java.math.BigDecimal.ZERO), wasted)
    }
    fun add() = kitchen.adjustStock(scope, item, item.adjust(true))
    fun toList() = kitchen.addToList(scope, item)
    PantrySwipe(swipes, "$section-${item.id}", item, step, ready && swipe,
        ::use, ::add, ::toList, ::remove) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            val large = largeText()
            Row(Modifier.testTag("$section-${item.id}").combinedClickable(enabled = ready, onClickLabel = "Edit food", onClick = edit,
                onLongClickLabel = "Adjust ${item.name}", onLongClick = { menu = true })
                .semantics {
                    if (ready) customActions = buildList {
                        if (!item.out) add(CustomAccessibilityAction("Use $step ${item.unit}") { use(); true })
                        add(CustomAccessibilityAction("Add $step ${item.unit}") { add(); true })
                        add(CustomAccessibilityAction("Add to shopping list") { toList(); true })
                        add(CustomAccessibilityAction("Copy to shopping list") { kitchen.copyToList(scope, item); true })
                        add(CustomAccessibilityAction("Delete") { remove(); true })
                    }
                }.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = if (large) Alignment.Top else Alignment.CenterVertically) {
                if (item.photo != null) {
                    KitchenPhoto(item.photo, 200, Modifier.padding(end = 10.dp).size(if (large) 36.dp else 48.dp))
                } else if (!large) {
                    Surface(Modifier.padding(end = 10.dp).size(36.dp), shape = androidx.compose.foundation.shape.CircleShape,
                        color = if (item.out) colors.surfaceVariant else colors.primaryContainer) {
                        Icon(painterResource(remember(item.category, item.name) { item.pantrySymbol() }), null, Modifier.padding(8.dp),
                            tint = if (item.out) colors.onSurfaceVariant else colors.primary)
                    }
                }
                TrailingDetailRow(Modifier.weight(1f), leading = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val description = listOf(item.brand, item.category).filter(String::isNotBlank).joinToString(" · ")
                        if (description.isNotEmpty()) Text(description, style = MaterialTheme.typography.bodySmall)
                        if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall)
                        if (showPlace) Text(item.place.name,
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        item.expires?.takeUnless { item.out }?.let { date ->
                            val days = ChronoUnit.DAYS.between(today, date)
                            val color = when {
                                days <= 0 -> colors.error
                                days <= 5 -> insightOrange()
                                else -> colors.onSurfaceVariant
                            }
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(painterResource(R.drawable.food_clock), null, Modifier.size(14.dp), tint = color)
                                Text(pantryExpiry(date, days), style = MaterialTheme.typography.bodySmall, color = color)
                            }
                        }
                    }
                }, trailing = {
                    Text(if (item.out) "Out" else item.amount, color = if (item.out) colors.error else colors.primary,
                        fontWeight = FontWeight.SemiBold)
                })
                StockActions(scope, item, today, ready, kitchen, step, menu, { menu = it }, ::use, ::remove)
            }
        }
    }
}
