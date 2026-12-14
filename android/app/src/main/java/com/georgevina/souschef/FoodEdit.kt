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

internal data class FoodDecision(val version: String, val keepMine: Boolean)

internal data class GroceryFields(
    val name: String, val amount: GroceryAmount, val place: Place, val expires: LocalDate?,
    val note: String, val category: String,
) {
    constructor(row: Food) : this(row.name, GroceryAmount(
        row.quantity.takeUnless { row.unspecified }?.stripTrailingZeros(), row.unit),
        row.place, row.expires, row.note, row.category)

    // Start from the live record, including checkmark, recipe, provenance and
    // any fields the editor doesn't expose. Only apply the cook's edits.
    fun merge(latest: Food, draft: Food, review: FieldReview): Food {
        val now = GroceryFields(latest)
        val mine = GroceryFields(draft)
        val portion = review.choose("Amount", amount, now.amount, mine.amount)
        return latest.copy(
            name = review.choose("Food name", name, now.name, mine.name),
            quantity = if (portion == now.amount) latest.quantity else draft.quantity,
            unspecified = portion.quantity == null, unit = portion.unit,
            place = review.choose("Put away in", place, now.place, mine.place),
            expires = review.choose("Use by", expires, now.expires, mine.expires),
            note = review.choose("Notes", note, now.note, mine.note),
            category = review.choose("Aisle", category, now.category, mine.category),
        )
    }
}

// Keep an editor snapshot separate from strict version checks for quick
// actions, refills and deletes. A different identity, label, photo, shared
// nutrition or stock status still needs a reload before editing.
internal data class PantryFields(
    val fields: GroceryFields, val brand: String, val protectedVersion: String,
) {
    constructor(scope: String, row: Food) : this(GroceryFields(row), row.brand, row.copy(
        quantity = if (row.out) BigDecimal.ZERO else BigDecimal.ONE,
        unit = "", place = Place.Pantry, expires = null, note = "", brand = "", category = ""
    ).foodVersion(scope))

    private data class Stock(val amount: GroceryAmount, val expires: LocalDate?) {
        override fun toString() = "$amount · " + (expires?.toString() ?: "No date")
    }

    fun merge(latest: Food, draft: Food, review: FieldReview): Food {
        val now = GroceryFields(latest)
        val mine = GroceryFields(draft)
        // A run-out decision refers to the amount and date that the cook
        // saw. Never silently attach it to a newer expiry or refill.
        val stock = if (draft.out != latest.out) {
            fun GroceryFields.stock() = Stock(amount, expires)
            review.choose("Amount and use-by date", fields.stock(), now.stock(), mine.stock())
        } else Stock(
            review.choose("Amount", fields.amount, now.amount, mine.amount),
            review.choose("Use by", fields.expires, now.expires, mine.expires)
        )
        return draft.copy(
            quantity = if (stock.amount == now.amount) latest.quantity else draft.quantity,
            unit = stock.amount.unit, expires = stock.expires,
            brand = review.choose("Brand", brand, latest.brand, draft.brand),
            place = review.choose("Store in", fields.place, now.place, mine.place),
            note = review.choose("Notes", fields.note, now.note, mine.note),
            category = review.choose("Category", fields.category, now.category, mine.category),
        )
    }
}

internal data class FoodReview(
    val scope: String, val id: String, val version: String, val grocery: GroceryFields?,
    val pantry: PantryFields? = null,
) {
    constructor(scope: String, row: Food) : this(scope, row.id, row.foodVersion(scope),
        if (row.shopping) GroceryFields(row) else null)

    companion object {
        fun editor(scope: String, row: Food): FoodReview {
            val review = FoodReview(scope, row)
            return if (row.shopping) review else review.copy(pantry = PantryFields(scope, row))
        }
    }

    fun canMerge(latest: FoodReview) = scope == latest.scope && id == latest.id &&
        if (grocery != null) latest.grocery != null
        else pantry != null && pantry.protectedVersion == latest.pantry?.protectedVersion

    fun merge(latest: Food, draft: Food, fields: FieldReview): Food =
        grocery?.merge(latest, draft, fields) ?: requireNotNull(pantry).merge(latest, draft, fields)
}

internal fun KitchenStore.saveReviewedFood(
    scope: String, review: FoodReview?, draft: Food, wasted: Boolean? = null, decision: FoodDecision? = null,
) = writableDatabase.transaction {
    if (scope != scopeId) throw FoodChanged()
    val latest = items().firstOrNull { it.id == draft.id }
    val next = when {
        review == null && latest == null -> draft
        review == null || latest == null || review.id != draft.id || review.scope != scope ||
            latest.shopping != draft.shopping || latest.shopping != (review.grocery != null) -> throw FoodChanged()
        review.grocery != null || review.pantry != null -> {
            val current = FoodReview.editor(scope, latest)
            if (!review.canMerge(current) || decision != null && decision.version != current.version) throw FoodChanged()
            val fields = FieldReview(decision?.keepMine ?: true)
            val combined = review.merge(latest, draft, fields)
            if (fields.conflicts.isNotEmpty() && decision == null) throw FoodChanged()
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

// The iOS "To list" action uses the same parser as quick entry. Copying
// the current amount and notes is a separate, explicit Android action.
internal fun KitchenStore.addToList(scope: String, row: Food, rules: Placement) =
    listFromStock(scope, row) { shoppingEntry(row.name, rules) }

internal fun KitchenStore.copyToList(scope: String, row: Food) =
    listFromStock(scope, row) { row.asPurchase() }

private fun KitchenStore.listFromStock(scope: String, row: Food, entry: () -> Food) = writableDatabase.transaction {
    if (scope != scopeId || row.shopping || items().none { it == row }) throw FoodChanged()
    save(entry())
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
