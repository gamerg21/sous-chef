package com.georgevina.souschef

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject

internal const val SYNC_BATCH_LIMIT = 200

// Only identities are recorded here. The last confirmed projection and the
// current kitchen remain the source of every operation and quantity delta.
internal fun SQLiteDatabase.addSyncGroups(upgrade: Boolean = false) {
    execSQL("""CREATE TABLE IF NOT EXISTS sync_groups (
        seq INTEGER PRIMARY KEY AUTOINCREMENT, action TEXT NOT NULL, record TEXT NOT NULL)""")
    if (upgrade && legacyStockChanges()) {
        // Earlier versions didn't record which rows a cook or restock touched.
        // Remember the pre-upgrade IDs until the first successful upload.
        execSQL("""INSERT INTO sync_groups(action,record)
            SELECT 'legacy',id FROM (
                SELECT id FROM cloud_base UNION SELECT id FROM server_base
                UNION SELECT id FROM food UNION SELECT id FROM outcomes
                UNION SELECT id FROM recipes UNION SELECT id FROM meals)""")
    }
}

// Do not tie together future edits to a clean upgraded kitchen. There
// may also be an unacknowledged request whose outcome is not yet known.
private fun SQLiteDatabase.legacyStockChanges(): Boolean {
    if (serverPending() != null ||
        rawQuery("SELECT 1 FROM cloud_attempt LIMIT 1", null).use { it.moveToFirst() }) return true
    val stock = rawQuery("SELECT id,quantity FROM food", null).use { cursor ->
        buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getDouble(1)) }
    }
    rawQuery("SELECT fields FROM server_base UNION ALL SELECT fields FROM cloud_base", null).use { cursor ->
        while (cursor.moveToNext()) {
            val row = try { JSONObject(cursor.getString(0)) } catch (_: org.json.JSONException) { return true }
            when (row.optString("recordType")) {
                "ShoppingItem" -> if (row.optString("recordName") !in stock) return true
                "PantryItem" -> {
                    val amount = row.optJSONObject("fields")?.optJSONObject("quantity")?.optDouble("value")
                    if (amount == null || stock[row.optString("recordName")] != amount) return true
                }
            }
        }
    }
    return false
}

// Called in the same SQLite transaction as the edit. A receipt may arrive
// after a second offline edit, so clearing a snapshot must leave newer links.
internal fun KitchenStore.linkEdits(ids: Collection<String>) {
    if (source == null || ids.size < 2) return
    val db = writableDatabase
    check(db.inTransaction())
    val action = newId()
    for (id in ids.distinct())
        db.execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)", arrayOf(action, id))
}

internal class SyncGroupTooLarge : Exception()

internal data class SyncBatches<T>(val pages: List<List<T>>, val through: Long) {
    fun confirmed(db: SQLiteDatabase) {
        if (through > 0) db.delete("sync_groups", "seq<=?", arrayOf(through.toString()))
    }
}

// Plan the whole immutable snapshot before sending anything. A recipe must
// travel with dependent creations/deletions, and overlapping local actions
// must stay together. Preserve the original operation order inside each page.
internal fun <T> SQLiteDatabase.syncBatches(
    changes: List<T>, before: Map<String, CloudRecord>, maxBytes: Int,
    record: (T) -> CloudRecord, deleted: (T) -> Boolean,
    photo: (T) -> Pair<String, Long>? = { null }, size: (T) -> Int
): SyncBatches<T> {
    val through = rawQuery("SELECT COALESCE(MAX(seq),0) FROM sync_groups", null).use {
        it.moveToFirst()
        it.getLong(0)
    }
    if (changes.isEmpty()) return SyncBatches(emptyList(), through)
    val costs = changes.map { size(it).toLong() + 1 }
    val photos = changes.map(photo)
    val photoLimit = 22_000_000L
    if (changes.size <= SYNC_BATCH_LIMIT && costs.sum() <= maxBytes &&
        photos.filterNotNull().toMap().values.sum() <= photoLimit)
        return SyncBatches(listOf(changes), through)

    val rows = changes.map(record)
    val positions = rows.indices.associateBy { rows[it].id }
    require(positions.size == rows.size)
    val parent = IntArray(rows.size) { it }
    fun root(index: Int): Int {
        var i = index
        while (parent[i] != i) {
            parent[i] = parent[parent[i]]
            i = parent[i]
        }
        return i
    }
    fun join(a: Int, b: Int) { parent[root(a)] = root(b) }

    val actions = mutableMapOf<String, Int>()
    val legacy = mutableListOf<Int>()
    rawQuery("SELECT action,record FROM sync_groups", null).use { cursor ->
        while (cursor.moveToNext()) {
            val index = positions[cursor.getString(1)] ?: continue
            val action = cursor.getString(0)
            if (action == "legacy") legacy.add(index)
            else join(index, actions.getOrPut(action) { index })
        }
    }
    // Deletions use the old row. With pre-upgrade stock changes or removals
    // there is no reliable way to split a cook or a purchase into subgroups.
    if (legacy.any { i ->
        val old = before[rows[i].id]
        old != null && old.type in setOf(CloudType.PantryItem, CloudType.ShoppingItem) &&
            (deleted(changes[i]) || old.fields["quantity"] != rows[i].fields["quantity"])
    }) {
        val stock = legacy.filter { rows[it].type != CloudType.Recipe || rows[it].fields["lastCookedAt"] != null }
        for (i in stock) join(i, stock.first())
    }

    val groceries = mutableMapOf<Pair<String, String>, Int>()
    for ((i, row) in rows.withIndex()) {
        for (version in listOfNotNull(row, before[row.id])) {
            positions[version.string("recipeUUID")]?.let { join(i, it) }
            if (version.type == CloudType.ShoppingItem && version.number("checked")?.toLong() != 1L) {
                val key = normalizeName(version.string("name")) to normalizeName(version.string("unit"))
                join(i, groceries.getOrPut(key) { i })
            }
        }
    }

    val pages = mutableListOf<List<T>>()
    var indices = mutableListOf<Int>()
    var bytes = 0L
    val staged = mutableMapOf<String, Long>()
    fun flush() {
        if (indices.isNotEmpty()) pages.add(indices.sorted().map { changes[it] })
        indices = mutableListOf()
        bytes = 0
        staged.clear()
    }
    for (group in rows.indices.groupBy(::root).values) {
        val cost = group.sumOf { costs[it] }
        val assets = group.mapNotNull { photos[it] }.toMap()
        if (group.size > SYNC_BATCH_LIMIT || cost > maxBytes || assets.values.sum() > photoLimit)
            throw SyncGroupTooLarge()
        if (indices.size + group.size > SYNC_BATCH_LIMIT || bytes + cost > maxBytes ||
            (staged + assets).values.sum() > photoLimit) flush()
        staged.putAll(assets)
        indices.addAll(group)
        bytes += cost
    }
    flush()
    return SyncBatches(pages, through)
}
