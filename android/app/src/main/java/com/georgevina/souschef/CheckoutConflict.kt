package com.georgevina.souschef

import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction

internal const val CHECKOUT_NOTICE =
    "A grocery changed or was removed on another device. Review purchases in Sync and Storage before syncing again."

internal class CheckoutConflict(edited: Boolean = false) :
    CloudFailure(if (edited) "CHECKOUT_EDITED" else "CHECKOUT_CONFLICT")

// Stocking links the removed grocery to the pantry lot in insertion order.
// Older v16 builds used a bare UUID for all actions. Recognize only the
// exact shopping deletion + pantry pair, never a legacy migration group,
// cook (recipe first), outcome, or household import (both rows present).
internal data class CheckoutLink(val action: String, val grocery: String, val stock: String) {
    val reviewing get() = action.startsWith("review:")
    val edited get() = action.startsWith("review:edited:")
}

internal fun SQLiteDatabase.checkouts(
    before: Map<String, CloudRecord>, local: Map<String, CloudRecord>,
    spent: (CheckoutLink) -> Unit = {},
): List<CheckoutLink> {
    val groups = linkedMapOf<String, MutableList<String>>()
    rawQuery("SELECT action,record FROM sync_groups WHERE action != 'legacy' ORDER BY seq", null).use { rows ->
        while (rows.moveToNext()) groups.getOrPut(rows.getString(0)) { mutableListOf() }.add(rows.getString(1))
    }
    // A refill may itself be used up and replaced before the next sync.
    // Only the last purchase can own the remaining stock in that slot.
    val purchases = mutableListOf<CheckoutLink>()
    for ((action, ids) in groups) {
        if (ids.size != 2) continue
        val (grocery, stock) = ids
        if (action.startsWith("purchase:") || action.startsWith("review:") ||
            before[grocery]?.type == CloudType.ShoppingItem && grocery !in local &&
                local[stock]?.type == CloudType.PantryItem) {
            purchases.add(CheckoutLink(action, grocery, stock))
        }
    }
    val latest = purchases.associateBy { it.stock }
    return purchases.filter { link ->
        if (before[link.grocery]?.type != CloudType.ShoppingItem || link.grocery in local) return@filter false
        val lot = local[link.stock]
        val active = latest[link.stock] == link && lot?.type == CloudType.PantryItem &&
            (lot.number("quantity")?.toDouble() ?: 0.0) > 0.0
        if (!active) spent(link)
        active
    }
}

// Mark both rows together, preserving their sequence and batching guarantees.
// No grocery name or shopping-list position is used to infer a duplicate.
internal fun SQLiteDatabase.markCheckoutReview(links: List<CheckoutLink>, edited: Boolean = false) {
    check(inTransaction())
    for (link in links) if (!link.reviewing || link.edited != edited) {
        val prefix = if (edited) "review:edited:" else "review:"
        execSQL("UPDATE sync_groups SET action=? WHERE action=?", arrayOf(prefix + newId(), link.action))
    }
}

internal data class CheckoutReview(
    val scope: String, val link: CheckoutLink, val name: String, val lot: Food, val prior: CloudRecord?,
    val request: CloudRecord?
)

internal fun KitchenStore.checkoutReviews(): List<CheckoutReview> {
    if (source !is ServerKey && source !is HouseholdKey) return emptyList()
    val db = readableDatabase
    if (!db.rawQuery("SELECT 1 FROM sync_groups WHERE action LIKE 'review:%' LIMIT 1", null)
            .use { it.moveToFirst() }) return emptyList()
    val baseline = if (source is ServerKey) serverBase().mapValues { it.value.row } else db.cloudBaseline()
    val foods = items().associateBy { it.id }
    return db.checkouts(baseline, foods.mapValues { CloudRecords.food(it.value) }).filter { it.reviewing }.map {
        CheckoutReview(scopeId, it, baseline.getValue(it.grocery).string("name"),
            foods.getValue(it.stock), baseline[it.stock], if (it.edited) baseline.getValue(it.grocery) else null)
    }
}

internal enum class CheckoutChoice { UseHousehold, KeepExtra, KeepRequest, RemoveRequest }

// An edited request still exists. Either restore it locally or keep the
// pending checkout paired with its stock. Never roll back the pantry lot.
// Comparing the complete review includes the observed grocery version.
internal fun KitchenStore.resolveCheckout(review: CheckoutReview, choice: CheckoutChoice, rules: Placement) {
    if (choice == CheckoutChoice.UseHousehold || choice == CheckoutChoice.KeepExtra)
        return resolveCheckout(review, choice == CheckoutChoice.KeepExtra)
    writableDatabase.transaction {
        val request = review.request ?: throw SQLException("Purchase changed")
        if (scopeId != review.scope || isDetached() || serverPending() != null ||
            rawQuery("SELECT 1 FROM cloud_attempt LIMIT 1", null).use { it.moveToFirst() } ||
            review !in checkoutReviews()) throw SQLException("Purchase changed")
        if (choice == CheckoutChoice.KeepRequest) {
            save(CloudRecords.toFood(request, placement = rules))
            if (delete("sync_groups", "action=?", arrayOf(review.link.action)) != 2)
                throw SQLException("Purchase changed")
        } else {
            execSQL("UPDATE sync_groups SET action=? WHERE action=?",
                arrayOf("purchase:" + newId(), review.link.action))
        }
    }
}

// The household already removed this grocery. Forget its deletion locally,
// so a subsequent sync cannot delete a new remote version. Revert only this
// device's unconfirmed lot. Another purchase always has an independent ID,
// even when two devices both refilled the same placeholder.
internal fun KitchenStore.resolveCheckout(review: CheckoutReview, separate: Boolean) {
    writableDatabase.transaction {
        if (scopeId != review.scope || review.link.edited || isDetached() || serverPending() != null ||
            rawQuery("SELECT 1 FROM cloud_attempt LIMIT 1", null).use { it.moveToFirst() } ||
            review !in checkoutReviews()) throw SQLException("Purchase changed")
        val table = if (source is ServerKey) "server_base" else "cloud_base"
        if (delete(table, "id=?", arrayOf(review.link.grocery)) != 1 ||
            delete("sync_groups", "action=?", arrayOf(review.link.action)) != 2)
            throw SQLException("Purchase changed")
        if (review.prior == null) {
            if (!separate) remove(review.lot)
        } else {
            if (review.prior.type != CloudType.PantryItem) throw SQLException("Pantry changed")
            save(CloudRecords.toFood(review.prior))
            if (separate) save(review.lot.copy(id = newId(), createdAt = System.currentTimeMillis()))
        }
    }
}
