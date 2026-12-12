package com.georgevina.souschef

import android.database.SQLException
import androidx.core.database.sqlite.transaction
import java.math.BigDecimal

private fun shoppingKey(name: String, unit: String) =
    stems(name).joinToString(" ").ifBlank { normalizeName(name) } to unit

// Only top up open rows sourced from this recipe. Leave manual and checked groceries alone.
private fun KitchenStore.addShortages(recipe: Recipe, plan: CookingPlan, placement: Placement): Int {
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
            save(Food(name = name, quantity = quantity ?: BigDecimal.ONE, unit = unit,
                place = placement.suggest(name) ?: Place.Pantry, shopping = true, recipeId = recipe.id,
                unspecified = quantity == null))
            changes++
        } else if (quantity != null) {
            val deficit = quantity - existing.sumOf { if (it.unspecified) BigDecimal.ZERO else it.quantity }
            if (deficit.signum() > 0) {
                val first = existing.first()
                save(first.copy(quantity = if (first.unspecified) deficit else first.quantity + deficit, unspecified = false))
                changes++
            }
        }
    }
    return changes
}

// Re-read inside the transaction. If another change invalidated the preview,
// never deduct from a different lot or overwrite an edited recipe.
internal fun KitchenStore.applyPlan(recipe: Recipe, scale: Double, preview: CookingPlan, cook: Boolean,
                                   addMissing: Boolean, placement: Placement): Int = writableDatabase.transaction {
    val current = recipes().firstOrNull { it.id == recipe.id }
    if (current != recipe || planner.plan(recipe.ingredients, items(), scale) != preview)
        throw StalePlan()
    if (cook) {
        for ((food, remaining) in preview.deductions) {
            if (remaining <= CookingPlanner.EPS) remove(food)
            else save(food.copy(quantity = remaining.toBigDecimal().stripTrailingZeros()))
        }
        writableDatabase.delete("cook", "recipeId = ?", arrayOf(recipe.id))
        val now = System.currentTimeMillis()
        saveRecipe(recipe.copy(lastCookedAt = now, updatedAt = now))
    }
    if (addMissing) addShortages(recipe, preview, placement) else 0
}

internal class StalePlan : SQLException("The kitchen changed. Review the ingredients again.")
