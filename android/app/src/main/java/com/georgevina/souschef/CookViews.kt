package com.georgevina.souschef

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun CookList(state: KitchenState, today: LocalDate, days: Int, soonOnly: Boolean, setSoon: (Boolean) -> Unit,
                      plan: (() -> Unit)?,
                      drag: PlanDrag?, cook: (PlannedMeal) -> Unit, open: (Recipe) -> Unit) {
    val ranked = remember(state.recipes, state.items, today, days) {
        state.suggestions(today, days).sortedWith(compareBy<Suggestion> { it.plan.missing.size }
            .thenByDescending { it.uses }
            .thenByDescending { it.recipe.favorited }.thenBy { it.recipe.lastCookedAt }.thenBy { it.recipe.title.lowercase() })
    }
    val usingUp = ranked.filter { it.soon.isNotEmpty() }.sortedWith(
        compareByDescending<Suggestion> { it.soon.size }.thenBy { it.soon.first().expires })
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
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RecipeThumbnail(next)
                        Column(Modifier.weight(1f)) {
                            Text("Today · ${tonight.slot.name}", style = MaterialTheme.typography.labelMedium)
                            Text(next.title, fontWeight = FontWeight.Bold)
                        }
                        Button({ cook(tonight) }, enabled = !state.busy) { Text("Cook meal") }
                    }
                }
            }
        }
        if (ranked.isEmpty()) item {
            InfoPanel("Nothing to cook yet", "Add ingredients to a recipe and stock your pantry to see what you can make.")
        } else item {
            val prompt = when (java.time.LocalTime.now().hour) {
                in 5..10 -> "What’s for breakfast?"
                in 11..15 -> "What’s for lunch?"
                else -> "What’s for dinner?"
            }
            val ready = ranked.count { it.plan.missing.isEmpty() }
            InfoPanel(prompt, "$ready of ${ranked.size} ready · ${usingUp.size} use food expiring within " +
                "$days ${if (days == 1) "day" else "days"}.")
            FilterChip(soonOnly, { setSoon(!soonOnly) }, { Text("Use it up") })
            if (soonOnly && usingUp.isEmpty()) Text("No recipes use food expiring soon.")
        }
        for ((title, rows) in sections) {
            if (rows.isNotEmpty()) item { SectionTitle(title) }
            items(rows, key = { it.recipe.id }) { row ->
                val recipe = row.recipe
                Surface(onClick = { open(recipe) }, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()
                    .planSource(drag, PlanSource.Recipe(recipe.id)).testTag("planRecipe-${recipe.id}")) {
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RecipeImage(recipe, Modifier.size(58.dp).clip(RoundedCornerShape(16.dp)), 200)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(listOfNotNull(row.plan.label, recipe.totalTimeMinutes?.let { "$it min" }).joinToString(" · "),
                                color = MaterialTheme.colorScheme.primary)
                            if (row.plan.missing.isNotEmpty()) Text("Need · " +
                                row.plan.missing.joinToString(limit = 3) { it.name }, style = MaterialTheme.typography.bodySmall)
                            if (row.soon.isNotEmpty()) {
                                val names = row.soon.filter { it.expires == row.soon.first().expires }.distinctBy { it.name }.joinToString(limit = 3) { it.name }
                                val until = java.time.temporal.ChronoUnit.DAYS.between(today, row.soon.first().expires!!)
                                val whenDue = when {
                                    until < 0 -> "Past date"
                                    until == 0L -> "Use today"
                                    until == 1L -> "Use tomorrow"
                                    else -> "Use within $until days"
                                }
                                Text("$whenDue · $names", color = insightOrange(), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecipeActions(recipe: Recipe, scale: Double, state: KitchenState, kitchen: Kitchen) {
    val plan = remember(recipe, state.items, scale) { kitchen.preview(recipe, scale, state.items) }
    val session = state.session
    val resume = session?.recipeId == recipe.id
    val context = LocalContext.current
    var planning by rememberSaveable { mutableStateOf(false) }
    if (planning) MealEditor(recipe, LocalDate.now(), null, state, kitchen, { planning = false }) {
        planning = false
        Toast.makeText(context, "Meal added for $it", Toast.LENGTH_SHORT).show()
    }
    var replace by rememberSaveable { mutableStateOf(false) }
    fun start() = kitchen.session(CookSession(recipe.id, scale))
    if (replace) ConfirmRemoval("End the current cook and start ${recipe.title}?", "Start over", { replace = false }) {
        replace = false
        start()
    }
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(plan.label, style = MaterialTheme.typography.titleMedium)
            plan.missing.forEach { Text("Need · " + it.line()) }
            plan.checks.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (plan.missing.isNotEmpty()) OutlinedButton(onClick = {
                kitchen.applyPlan(recipe, scale, plan, cook = false, addMissing = true) { count ->
                    val message = if (count == 0) "Already on your list" else "Updated $count shopping items"
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }, enabled = !state.busy) { Text("Add missing to shopping") }
            Button(onClick = {
                when {
                    resume -> kitchen.session(requireNotNull(session).copy(showing = true))
                    session?.keep == true -> replace = true
                    else -> start()
                }
            }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (resume) "Resume cooking" else "Start cooking")
            }
            TextButton({ planning = true }, Modifier.fillMaxWidth(), enabled = !state.busy) { Text("Add to meal plan") }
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
