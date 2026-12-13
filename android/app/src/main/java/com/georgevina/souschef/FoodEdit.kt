package com.georgevina.souschef

import androidx.core.database.sqlite.transaction
import java.math.BigDecimal
import java.time.LocalDate

internal class FoodChanged : android.database.SQLException("Item changed")

// A quantity only makes sense in the unit selected with it. A blank quantity
// is an explicit shopping-list choice and must survive the same round trip.
internal data class GroceryAmount(val quantity: BigDecimal?, val unit: String) {
    override fun toString() = listOfNotNull(quantity?.toPlainString(), unit.ifBlank { null })
        .joinToString(" ").ifBlank { "Unspecified" }
}

internal data class GroceryDecision(val version: String, val keepMine: Boolean)
internal data class GroceryConflict(val label: String, val household: String, val mine: String)

internal data class GroceryFields(
    val name: String, val amount: GroceryAmount, val place: Place, val expires: LocalDate?,
    val note: String, val category: String,
) {
    constructor(row: Food) : this(row.name, GroceryAmount(
        row.quantity.takeUnless { row.unspecified }?.stripTrailingZeros(), row.unit),
        row.place, row.expires, row.note, row.category)

    // Start from the live record, including checkmark, recipe, provenance and
    // any fields the editor doesn't expose. Only apply the cook's edits.
    fun merge(latest: Food, draft: Food, conflicts: MutableList<GroceryConflict>, keepMine: Boolean = true): Food {
        val now = GroceryFields(latest)
        val mine = GroceryFields(draft)
        fun <T> choose(label: String, base: T, current: T, proposed: T): T {
            if (proposed == base) return current
            if (current != base && current != proposed) {
                fun display(value: T) = value?.toString()?.ifBlank { null } ?: "None"
                conflicts += GroceryConflict(label, display(current), display(proposed))
                if (!keepMine) return current
            }
            return proposed
        }
        val portion = choose("Amount", amount, now.amount, mine.amount)
        return latest.copy(
            name = choose("Food name", name, now.name, mine.name),
            quantity = if (portion == now.amount) latest.quantity else draft.quantity,
            unspecified = portion.quantity == null, unit = portion.unit,
            place = choose("Put away in", place, now.place, mine.place),
            expires = choose("Use by", expires, now.expires, mine.expires),
            note = choose("Notes", note, now.note, mine.note),
            category = choose("Aisle", category, now.category, mine.category),
        )
    }
}

internal data class FoodReview(
    val scope: String, val id: String, val version: String, val grocery: GroceryFields?,
) {
    constructor(scope: String, row: Food) : this(scope, row.id, row.foodVersion(scope),
        if (row.shopping) GroceryFields(row) else null)
}

internal fun KitchenStore.saveReviewedFood(
    scope: String, review: FoodReview?, draft: Food, wasted: Boolean? = null, decision: GroceryDecision? = null,
) = writableDatabase.transaction {
    if (scope != scopeId) throw FoodChanged()
    val latest = items().firstOrNull { it.id == draft.id }
    val next = when {
        review == null && latest == null -> draft
        review == null || latest == null || review.id != draft.id || review.scope != scope ||
            latest.shopping != draft.shopping || latest.shopping != (review.grocery != null) -> throw FoodChanged()
        review.grocery != null -> {
            if (decision != null && decision.version != latest.foodVersion(scope)) throw FoodChanged()
            val conflicts = mutableListOf<GroceryConflict>()
            val combined = review.grocery.merge(latest, draft, conflicts, decision?.keepMine ?: true)
            if (conflicts.isNotEmpty() && decision == null) throw FoodChanged()
            combined
        }
        review.version != latest.foodVersion(scope) -> throw FoodChanged()
        else -> draft
    }
    if (next != latest) saveEdit(next, wasted)
}

internal fun KitchenStore.markBought(scope: String, row: Food) = writableDatabase.transaction {
    if (scope != scopeId || !row.shopping) throw FoodChanged()
    val latest = items().find { it.shopping && it.id == row.id } ?: throw FoodChanged()
    // Two devices checking the same box must leave it checked.
    if (latest.checked == row.checked) save(latest.copy(checked = !row.checked))
}

internal fun KitchenStore.copyToList(scope: String, row: Food) = writableDatabase.transaction {
    if (scope != scopeId || row.shopping || items().none { it == row }) throw FoodChanged()
    save(row.asPurchase())
}

// A draft may survive a restart. Keep a compact snapshot of the original
// row and kitchen, independent of edits to the amount, place, unit and date.
// JSON distinguishes empty, absent and embedded delimiters in user text.
internal fun Food.foodVersion(scope: String): String {
    val fields = org.json.JSONArray(listOf(scope, id, name, quantity.stripTrailingZeros().toPlainString(),
        unit, place.name, expires?.toString(), shopping, checked, recipeId, unspecified, note, createdAt,
        brand, category, barcode, source, photo, nutritionJSON, foodFactsJSON))
    val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(fields.toString().toByteArray())
    return java.util.Base64.getEncoder().encodeToString(bytes)
}
