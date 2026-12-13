package com.georgevina.souschef

import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction

internal const val AMOUNT_NOTICE =
    "Two devices changed the same amount. Review amounts in Sync and Storage before syncing again."

internal class AmountConflict : CloudFailure("AMOUNT_CONFLICT")

// A shopping row may omit either field. Comparing both keys also preserves
// the distinction between an unquantified grocery and one explicit item.
internal fun CloudRecord.sameAmount(other: CloudRecord) =
    fields["quantity"] == other.fields["quantity"] && fields["unit"] == other.fields["unit"]

// Just the identity goes into the action journal. The latest confirmed
// household measurement stays in the sync baseline, and the offline one in food.
internal fun SQLiteDatabase.amountMarkers(): Set<String> =
    rawQuery("SELECT record FROM sync_groups WHERE action LIKE 'amount:%' ORDER BY seq", null).use { rows ->
        buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
    }

internal fun SQLiteDatabase.markAmount(id: String) {
    check(inTransaction())
    execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)", arrayOf("amount:$id", id))
}

internal data class AmountReview(val scope: String, val mine: Food, val household: CloudRecord) {
    val theirs get() = CloudRecords.toFood(household)
}

internal fun KitchenStore.amountReviews(): List<AmountReview> {
    if (source !is ServerKey && household == null) return emptyList()
    val ids = readableDatabase.amountMarkers()
    if (ids.isEmpty()) return emptyList()
    val baseline = if (source is ServerKey) serverBase().mapValues { it.value.row }
        else readableDatabase.cloudBaseline()
    return items().filter { it.id in ids }.mapNotNull { food ->
        val original = baseline[food.id] ?: return@mapNotNull null
        val local = CloudRecords.food(food)
        if (original.type == local.type && !local.sameAmount(original)) AmountReview(scopeId, food, original)
        else null
    }
}

internal fun KitchenStore.resolveAmount(review: AmountReview, keepMine: Boolean) {
    writableDatabase.transaction {
        if (scopeId != review.scope || isDetached() || serverPending() != null ||
            rawQuery("SELECT 1 FROM cloud_attempt LIMIT 1", null).use { it.moveToFirst() } ||
            review !in amountReviews()) throw SQLException("Amount changed")
        val mine = review.mine
        if (!keepMine) {
            val theirs = review.theirs
            save(mine.copy(quantity = theirs.quantity, unit = theirs.unit, unspecified = theirs.unspecified))
            clearConsumption(mine.id)
        }
        if (delete("sync_groups", "action=?", arrayOf("amount:${mine.id}")) != 1)
            throw SQLException("Amount changed")
    }
}
