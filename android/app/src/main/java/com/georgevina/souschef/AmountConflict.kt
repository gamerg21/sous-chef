package com.georgevina.souschef

import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import org.json.JSONObject

internal const val AMOUNT_NOTICE =
    "Review amounts in Sync and Storage before syncing again."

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

// A confirmed choice is absolute. Recheck it against the next snapshot
// before sending, even if the household kept the same unit.
internal fun SQLiteDatabase.chosenAmounts(): Set<String> =
    rawQuery("SELECT record FROM sync_groups WHERE action LIKE 'chosen:%'", null).use { rows ->
        buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
    }

internal fun SQLiteDatabase.attemptedAmount(id: String): String? =
    rawQuery("SELECT fields FROM cloud_base WHERE id=?", arrayOf(id)).use { rows ->
        if (rows.moveToFirst()) JSONObject(rows.getString(0)).opt("attemptedAmount") as? String else null
    }

internal fun Food.reviewAmount() = when {
    !unspecified -> amount
    unit.isBlank() -> "No amount"
    else -> "No quantity ($unit)"
}

internal data class AmountReview(val scope: String, val mine: Food, val household: CloudRecord,
                                 val attempted: String? = null) {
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
        if (original.type != local.type || local.sameAmount(original)) return@mapNotNull null
        AmountReview(scopeId, food, original, if (household == null) null else readableDatabase.attemptedAmount(food.id))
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
        } else if (household != null) {
            execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)", arrayOf("chosen:${mine.id}", mine.id))
        }
        if (review.attempted != null) {
            val cache = rawQuery("SELECT fields FROM cloud_base WHERE id=?", arrayOf(mine.id)).use {
                check(it.moveToFirst())
                JSONObject(it.getString(0))
            }
            cache.remove("attemptedAmount")
            execSQL("UPDATE cloud_base SET fields=? WHERE id=?", arrayOf(cache.toString(), mine.id))
        }
        if (delete("sync_groups", "action=?", arrayOf("amount:${mine.id}")) != 1)
            throw SQLException("Amount changed")
    }
}
