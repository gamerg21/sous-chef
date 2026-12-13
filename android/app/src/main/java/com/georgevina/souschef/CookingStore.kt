package com.georgevina.souschef

import android.database.SQLException
import androidx.core.database.sqlite.transaction
import java.math.BigDecimal

private fun shoppingKey(name: String, unit: String) =
    stems(name).joinToString(" ").ifBlank { normalizeName(name) } to unit

// Only top up open rows sourced from this recipe. Leave manual and checked groceries alone.
private fun KitchenStore.addShortages(recipe: Recipe, plan: CookingPlan, placement: Placement,
                                      linked: MutableList<String>): Int {
    val open = items().filter { it.shopping && !it.checked && it.recipeId == recipe.id }
        .groupBy { shoppingKey(it.name, it.unit) }
    val groups = plan.missing.groupBy { shoppingKey(it.name, it.unit) }
    var changes = 0
    for ((key, lines) in groups) {
        val name = lines.first().name
        val unit = lines.first().unit
        val quantity = if (lines.any { it.quantity == null }) null else lines.sumOf { it.quantity!!.toBigDecimal() }
        val existing = open[key].orEmpty()
        if (existing.isEmpty()) {
            val row = Food(name = name, quantity = quantity ?: BigDecimal.ONE, unit = unit,
                category = Aisles.guess(name).orEmpty(), place = placement.suggest(name) ?: Place.Pantry, shopping = true, recipeId = recipe.id,
                unspecified = quantity == null)
            save(row)
            linked.add(row.id)
            changes++
        } else if (quantity != null) {
            val deficit = quantity - existing.sumOf { if (it.unspecified) BigDecimal.ZERO else it.quantity }
            if (deficit.signum() > 0) {
                val first = existing.first()
                linked.add(first.id)
                save(first.copy(quantity = if (first.unspecified) deficit else first.quantity + deficit, unspecified = false))
                changes++
            }
        }
    }
    return changes
}

internal data class CookReview(val kitchen: String, val session: CookSession, val meal: PlannedMeal?)

internal fun KitchenState.cookReview(current: CookSession) =
    CookReview(selected, current, meals.find { it.id == current.mealId })

// Re-read inside the transaction. If another change invalidated the preview,
// never deduct from a different lot or overwrite an edited recipe.
internal fun KitchenStore.applyPlan(recipe: Recipe, scale: Double, preview: CookingPlan, cook: Boolean,
                                   addMissing: Boolean, placement: Placement, keepResult: Boolean = false,
                                   expected: CookReview? = null): Int = writableDatabase.transaction {
    val current = storedRecipe(recipe.id)
    if (current != recipe || planner.plan(recipe.ingredients, items(), scale) != preview)
        throw StalePlan()
    val session = if (cook) cookSession() else null
    // The same dish and servings can be scheduled twice. Only the session
    // behind this particular finish screen may spend stock for its meal.
    if (expected != null && (expected.kitchen != scopeId || expected.session != session ||
            !session.showing || session.addMissing != addMissing)) throw StalePlan()
    if (keepResult && session == null) throw StalePlan()
    if (session != null && (session.recipeId != recipe.id || session.added != null || session.scale != scale))
        throw StalePlan()
    val linked = mutableListOf<String>()
    val planned = session?.mealId?.let { id ->
        meals().find { it.id == id && it.recipeId == recipe.id && it.cookedAt == null &&
            it.scale(recipe) == scale } ?: throw StalePlan()
    }
    if (expected != null && expected.meal != planned) throw StalePlan()
    if (cook) {
        if (serverCookState() != ServerCookState.None || session?.serverToken != null) throw StalePlan()
        linked.add(recipe.id)
        for ((food, remaining) in preview.deductions) {
            linked.add(food.id)
            if (remaining <= CookingPlanner.EPS) {
                if (food.expires != null) {
                    val outcome = PantryOutcome(food.name, false, java.time.LocalDate.now(), food.expires)
                    recordOutcome(outcome)
                    linked.add(outcome.id)
                }
                // A server kitchen might have been restocked by another cook
                // while offline. Sync the deduction, never delete their refill.
                if (source is ServerKey) save(food.copy(quantity = BigDecimal.ZERO, expires = null))
                else remove(food)
            } else save(food.copy(quantity = remaining.toBigDecimal().stripTrailingZeros()))
            if (household != null) writableDatabase.markConsumed(food.id)
        }
        val now = System.currentTimeMillis()
        planned?.let { meal ->
            linked.add(meal.id)
            saveMeal(meal.copy(cookedAt = now, updatedAt = now))
        }
        writableDatabase.delete("cook", "recipeId = ?", arrayOf(recipe.id))
        saveRecipe(recipe.copy(lastCookedAt = now, updatedAt = now))
    }
    val added = when {
        !addMissing -> 0
        planned == null -> addShortages(recipe, preview, placement, linked)
        else -> {
            // A weekly shop already covers these amounts, even on non-recipe rows.
            val gap = MealPlanner.gap(MealPlanner.combine(preview.missing), items(), placement)
            gap.changes.forEach { save(it); linked.add(it.id) }
            gap.changes.size
        }
    }
    if (cook) linkEdits(linked)
    if (keepResult && session != null) updateSession(session.copy(added = added, touchedAt = System.currentTimeMillis()))
    added
}

internal class StalePlan : SQLException("The kitchen changed. Review the ingredients again.")
