package com.georgevina.souschef

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal fun KitchenState.canStartCook(recipe: Recipe, meal: PlannedMeal? = null): Boolean =
    !busy && !error && meal?.cookedAt == null && (serverCook == ServerCookState.None ||
        session?.serverToken != null && session.recipeId == recipe.id && (meal == null || session.mealId == meal.id))

private data class CookRequest(val recipe: Recipe, val scale: Double, val meal: PlannedMeal?) {
    fun start() = CookSession(recipe.id, scale, mealId = meal?.id)
}

// Recipe detail, suggestions, the upcoming meal and the week plan all share
// this decision. Never reuse a confirmation after the cook or kitchen changes.
@Composable
internal fun cookStarter(state: KitchenState, kitchen: Kitchen): (Recipe, Double, PlannedMeal?) -> Unit {
    val current = state.session
    var waiting by remember(state.selected, current, state.serverCook) { mutableStateOf<CookRequest?>(null) }
    val request = waiting
    if (request != null && current != null) {
        val title = state.recipes.find { it.id == current.recipeId }?.title ?: "a recipe"
        if (request.recipe !in state.recipes || request.meal != null && request.meal !in state.meals) {
            AlertDialog(onDismissRequest = { waiting = null }, title = { Text("Cooking plans changed") },
                text = { Text("Review the updated recipe and meal before switching. Your current cook is saved.") },
                confirmButton = { TextButton({ waiting = null }) { Text("OK") } })
        } else {
            ConfirmCookExit(current, title, request.recipe.title, request.meal,
                state.canStartCook(request.recipe, request.meal), { waiting = null }) {
                waiting = null
                kitchen.session(request.start(), state)
            }
        }
    }
    return start@{ recipe, scale, meal ->
        if (!state.canStartCook(recipe, meal)) return@start
        val next = CookRequest(recipe, scale, meal)
        when {
            current != null && current.recipeId == recipe.id &&
                (meal == null || current.mealId == null || current.mealId == meal.id) -> {
                val linked = if (meal != null && current.mealId == null)
                    current.copy(mealId = meal.id, scale = scale) else current
                kitchen.session(linked.copy(showing = true), state)
            }
            current?.keep == true -> waiting = next
            else -> kitchen.session(next.start(), state)
        }
    }
}

@Composable
internal fun ConfirmCookExit(current: CookSession, title: String, next: String?, meal: PlannedMeal?,
                             enabled: Boolean, dismiss: () -> Unit, confirm: () -> Unit) {
    // Only wake when a timer expires. The resume bar owns timer alerts.
    val running by produceState(current.timers.count { it.ends > System.currentTimeMillis() }, current.timers) {
        while (true) {
            val now = System.currentTimeMillis()
            val active = current.timers.filter { it.ends > now }
            value = active.size
            if (active.isEmpty()) break
            delay(active.minOf { it.ends } - now)
        }
    }
    AlertDialog(onDismissRequest = dismiss,
        icon = { Icon(painterResource(R.drawable.cook), null) },
        title = { Text(if (next == null) "Stop cooking?" else "Switch recipes?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("You’re still cooking $title.", style = MaterialTheme.typography.titleMedium)
                if (next != null) {
                    Text("Start $next instead?")
                    if (meal != null) Text(listOfNotNull(meal.day.label(), meal.slot.name,
                        meal.servings?.let { "Serves $it" }).joinToString(" · "))
                }
                Text(when (running) {
                    0 -> "Your place in the recipe will be cleared."
                    1 -> "Your place will be cleared and 1 running timer will stop."
                    else -> "Your place will be cleared and $running running timers will stop."
                })
            }
        },
        confirmButton = {
            TextButton(confirm, enabled = enabled, colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.error)) {
                Text(if (next == null) "Stop cooking" else "Stop and switch")
            }
        },
        dismissButton = { TextButton(dismiss) { Text("Keep cooking") } })
}
