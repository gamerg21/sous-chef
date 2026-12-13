package com.georgevina.souschef

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import android.widget.Toast
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val planSlots = listOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner)

internal class PlanWeek(val start: LocalDate, val needs: WeekNeeds, val gap: ListGap, state: KitchenState) {
    val days = List(7) { start.plusDays(it.toLong()) }
    val recipes = state.recipes.associateBy { it.id }
    val slots = state.meals.filter { it.day in days }.sortedBy { it.createdAt }
        .groupBy { PlanTarget(it.day, it.slot) }
    val filled = slots.keys.count { it.slot in planSlots }
    val open = slots.values.sumOf { group -> group.count { it.cookedAt == null } }
}

@Composable
internal fun rememberPlanWeek(start: LocalDate, state: KitchenState, kitchen: Kitchen): PlanWeek =
    remember(start, state.selected, state.recipes, state.items, state.meals, state.placement) {
        val needs = kitchen.week(start, state)
        PlanWeek(start, needs, MealPlanner.gap(needs.missing, state.items, requireNotNull(state.placement)), state)
    }

@Composable
internal fun WeekChecks(week: PlanWeek) {
    val checks = week.needs.checks
    if (checks.isEmpty()) return
    var expanded by rememberSaveable(week.start.toString()) { mutableStateOf(false) }
    TextButton({ expanded = !expanded }) {
        Text(if (expanded) "Hide checks" else "Review amounts (${checks.size})")
    }
    if (expanded) checks.distinct().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
internal fun PlanNavigation(week: PlanWeek, today: LocalDate, move: (LocalDate) -> Unit) {
    val current = MealPlanner.start(today)
    val title = when (week.start) {
        current -> "This week"
        current.plusWeeks(1) -> "Next week"
        current.minusWeeks(1) -> "Last week"
        else -> "Meal plan"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val short = DateTimeFormatter.ofPattern("MMM d")
            val long = DateTimeFormatter.ofPattern("MMM d, yyyy")
            Text(week.start.format(short) + " – " + week.days.last().format(long),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton({ move(week.start.minusWeeks(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week") }
        if (week.start != current) {
            if (largeText()) IconButton({ move(current) }) { Icon(Icons.Default.DateRange, "This week") }
            else TextButton({ move(current) }) { Text("This week") }
        }
        IconButton({ move(week.start.plusWeeks(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week") }
    }
}

@Composable
internal fun weekShoppingAction(kitchen: Kitchen, selected: String, start: LocalDate): () -> Unit {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    return {
        kitchen.shopWeek(start, selected) { result ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
internal fun WeekSummary(week: PlanWeek, grid: Boolean, busy: Boolean, shop: () -> Unit) {
    val needs = week.needs
    val gap = week.gap
    val count = needs.missing.size
    val colors = MaterialTheme.colorScheme
    Surface(color = if (grid) colors.surface else colors.primaryContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (grid) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${week.filled} of 21 meals", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (day in week.days) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (slot in planSlots) {
                                val filled = PlanTarget(day, slot) in week.slots
                                Spacer(Modifier.size(10.dp).background(if (filled) colors.primary else colors.outlineVariant,
                                    RoundedCornerShape(3.dp)))
                            }
                        }
                    }
                }
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.ShoppingCart, null)
                Text("This week’s groceries", Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            val summary = when {
                week.slots.isEmpty() && grid -> "Hold a recipe, then drag it to a day. Or tap a meal to choose a recipe."
                week.open == 0 -> if (!grid || week.slots.isEmpty()) "No meals left to shop for" else "Every meal is cooked."
                needs.count < week.open -> "Some planned recipes are unavailable. Check the plan before shopping."
                count == 0 && needs.checks.isEmpty() -> "Your pantry covers this week."
                count == 0 -> "Check ingredient amounts before shopping."
                else -> "${week.open} " + (if (week.open == 1) "meal" else "meals") + " · $count " +
                    (if (count == 1) "item" else "items") + " missing from the pantry"
            }
            Text(summary, style = MaterialTheme.typography.bodyMedium)
            if (count > 0 && !grid) Text(needs.missing.take(4).joinToString(" · ") { it.copy(note = "").line() } +
                if (count > 4) " …" else "")
            WeekChecks(week)
            if (gap.remaining > 0) {
                if (gap.covered > 0) Text("${gap.covered} already on your list")
                Button(shop, enabled = !busy, modifier = if (grid) Modifier else Modifier.fillMaxWidth()) {
                    Text(if (gap.covered == 0) "Add week to shopping" else "Add ${gap.remaining} more to list")
                }
            } else if (gap.needs > 0) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.CheckCircle, null)
                Text("Everything for the week is on your list",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun WeekTimeline(week: PlanWeek, state: KitchenState, kitchen: Kitchen, today: LocalDate,
                          drag: PlanDrag, scroll: ScrollState, shop: () -> Unit, pick: (PlanTarget) -> Unit,
                          manage: (PlanTarget) -> Unit, open: (Recipe) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().onGloballyPositioned { drag.viewport = it }) {
        Column(Modifier.verticalScroll(scroll).padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WeekSummary(week, true, state.busy, shop)
            for (day in week.days) key(day) {
                val past = day < today
                val isToday = day == today
                Row(Modifier.fillMaxWidth().alpha(if (past) .8f else 1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val badge = if (isToday) colors.primary else colors.surface
                    Column(Modifier.widthIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                        .background(badge).clickable(enabled = !state.busy) { pick(PlanTarget(day, MealSlot.Dinner)) }
                        .semantics { contentDescription = "Add meal for ${day.label()}" }
                        .padding(vertical = 8.dp, horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val text = if (isToday) colors.onPrimary else colors.onSurface
                        Text(day.format(DateTimeFormatter.ofPattern("EEE")).uppercase(), color = text,
                            style = MaterialTheme.typography.labelSmall)
                        Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold, color = text)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            planSlots.forEach { slot ->
                                val target = PlanTarget(day, slot)
                                val rows = week.slots[target].orEmpty()
                                val first = rows.firstOrNull()
                                val recipe = week.recipes[first?.recipeId]
                                val missing = remember(first, recipe, state.items) {
                                    if (first != null && first.cookedAt == null && recipe != null &&
                                        recipe.ingredients.isNotEmpty()) kitchen.preview(recipe, first.scale(recipe), state.items).missing.size
                                    else null
                                }
                                MealCell(Modifier.weight(1f), target, rows, recipe, missing, drag, past, state.busy,
                                    click = {
                                        when {
                                            first == null -> pick(target)
                                            rows.size > 1 || recipe == null -> manage(target)
                                            else -> open(recipe)
                                        }
                                    }, manage = { manage(target) })
                            }
                        }
                        val snack = PlanTarget(day, MealSlot.Snack)
                        week.slots[snack]?.forEach { meal ->
                            AssistChip({ manage(snack) }, label = {
                                Text(week.recipes[meal.recipeId]?.title ?: "Snack", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }, modifier = Modifier.planSource(drag, PlanSource.Meal(meal.id)), enabled = !state.busy)
                        }
                    }
                }
            }
        }
    }
}

private fun MealSlot.wash() = when (this) {
    MealSlot.Breakfast -> listOf(Color(0xFFF59429), Color(0xFFDB542E))
    MealSlot.Lunch -> listOf(Color(0xFF33BD85), Color(0xFF008C78))
    MealSlot.Dinner -> listOf(Color(0xFF6B66ED), Color(0xFF4538AD))
    MealSlot.Snack -> listOf(Color(0xFFED5C8C), Color(0xFFBF3878))
}

@Composable
private fun MealCell(modifier: Modifier, target: PlanTarget, meals: List<PlannedMeal>, recipe: Recipe?,
                     missing: Int?, drag: PlanDrag, past: Boolean, busy: Boolean,
                     click: () -> Unit, manage: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = drag.hover == target
    val first = meals.firstOrNull()
    val title = recipe?.title ?: "Recipe unavailable"
    val shape = RoundedCornerShape(15.dp)
    val location = "${target.slot.name}, ${target.day.label()}"
    val frame = if (active) colors.primary else if (drag.active != null) colors.primary.copy(alpha = .6f)
        else colors.outlineVariant
    val tile = if (first == null) modifier else modifier.planSource(drag, PlanSource.Meal(first.id))
    Box(tile.heightIn(min = if (past) 52.dp else 78.dp).planTarget(drag, target)
        .testTag("planWell-${target.day}-${target.slot.name.lowercase()}")
        .clip(shape).background(if (first == null && drag.active != null) colors.primaryContainer else colors.surface)
        .border(if (active) 3.dp else 1.dp, frame, shape)
        .clickable(enabled = !busy, role = Role.Button, onClick = click)
        .semantics {
            contentDescription = if (first == null) "Plan $location" else
                "$location, $title" + (if (meals.size > 1) ", ${meals.size} meals" else "") +
                    (if (first.cookedAt != null) ", cooked" else if (missing == 0) ", ready" else missing?.let { ", need $it" }.orEmpty())
            if (first != null) customActions = listOf(CustomAccessibilityAction("Meal actions") { manage(); true })
        }, contentAlignment = Alignment.Center) {
        if (first == null) {
            Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Add, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                Text(target.slot.name, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            }
        } else {
            if (recipe?.photo == null) Spacer(Modifier.matchParentSize().background(Brush.linearGradient(target.slot.wash())))
            else RecipeImage(recipe, Modifier.matchParentSize(), 400)
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .75f)))))
            Column(Modifier.fillMaxWidth().padding(7.dp), horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (meals.size > 1) Text("+${meals.size - 1}", color = Color.White,
                        modifier = Modifier.background(Color.Black.copy(alpha = .45f), CircleShape).padding(horizontal = 5.dp),
                        style = MaterialTheme.typography.labelSmall)
                    if (first.cookedAt != null) Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp), tint = Color.White)
                    else if (missing != null) Spacer(Modifier.size(12.dp).background(
                        if (missing == 0) Color(0xFF007950) else Color(0xFFFF9F25), CircleShape).border(1.dp, Color.White, CircleShape))
                }
                Spacer(Modifier.height(5.dp))
                Text(title, color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth(), maxLines = if (past) 1 else 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (active) Box(Modifier.matchParentSize().background(colors.primary.copy(alpha = .86f)),
            contentAlignment = Alignment.Center) {
            Text(if (drag.active is PlanSource.Meal) "Move" else "Add", color = colors.onPrimary)
        }
    }
}
