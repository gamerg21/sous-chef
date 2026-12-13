package com.georgevina.souschef

import androidx.core.database.sqlite.transaction

internal class MealChanged(val reviewable: Boolean = false) : android.database.SQLException("Meal changed")

internal data class MealDecision(val reviewed: PlannedMeal, val keepMine: Boolean)

private data class Schedule(val mealDay: java.time.LocalDate, val slot: MealSlot) {
    constructor(meal: PlannedMeal) : this(meal.day, meal.slot)
    override fun toString() = "${mealDay.label()}, ${mealDay.year} · $slot"
}

// Keep day and slot together. Two independent moves must not create a
// third time that neither cook chose. Marking cooked twice is idempotent.
internal fun PlannedMeal.mergeEdits(latest: PlannedMeal, draft: PlannedMeal, review: FieldReview): PlannedMeal {
    val schedule = review.choose("When", Schedule(this), Schedule(latest), Schedule(draft))
    val cooked = when {
        cookedAt == draft.cookedAt -> latest.cookedAt
        draft.cookedAt != null -> latest.cookedAt ?: draft.cookedAt
        else -> review.choose("Cooked", cookedAt, latest.cookedAt, null) { stamp ->
            stamp?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "Not cooked"
        }
    }
    return latest.copy(day = schedule.mealDay, slot = schedule.slot, cookedAt = cooked,
        servings = review.choose("Servings", servings, latest.servings, draft.servings),
        note = review.choose("Meal notes", note, latest.note, draft.note))
}

internal fun KitchenStore.saveReviewedMeal(
    scope: String, before: PlannedMeal?, draft: PlannedMeal, decision: MealDecision? = null,
    recipeWasMissing: Boolean = false,
): PlannedMeal = writableDatabase.transaction {
    if (scopeId != scope) throw MealChanged()
    val latest = meals().find { it.id == draft.id }
    val recipe = storedRecipe(draft.recipeId)
    // A synced meal can outlive its recipe. Keep its schedule and status
    // editable, but never add a plan for a recipe that just disappeared.
    if (recipe == null && (before == null || !recipeWasMissing)) throw MealChanged()
    val next = when {
        before == null && latest == null && decision == null -> draft
        before == null || latest == null || before.id != draft.id || before.recipeId != draft.recipeId ||
            latest.recipeId != draft.recipeId -> throw MealChanged()
        decision != null && decision.reviewed != latest -> throw MealChanged(reviewable = true)
        else -> {
            val review = FieldReview(decision?.keepMine ?: true)
            val merged = before.mergeEdits(latest, draft, review)
            if (review.conflicts.isNotEmpty() && decision == null) throw MealChanged(reviewable = true)
            merged
        }
    }
    if (next == latest) return@transaction latest
    val saved = next.copy(updatedAt = System.currentTimeMillis())
    saveMeal(saved)
    val current = editableCook()
    if (recipe != null && current?.mealId == saved.id && current.recipeId == recipe.id) {
        if (saved.cookedAt != null && latest?.cookedAt == null) updateSession(null)
        else if (saved.cookedAt == null) adjustCooking(current, recipe, recipe)
    }
    saved
}
