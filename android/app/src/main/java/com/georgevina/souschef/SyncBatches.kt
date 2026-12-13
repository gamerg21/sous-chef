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
internal fun KitchenStore.linkEdits(ids: Collection<String>, purchase: Boolean = false) {
    if (source == null || ids.size < 2) return
    val db = writableDatabase
    check(db.inTransaction())
    val action = if (purchase) "purchase:" + newId() else newId()
    for (id in ids.distinct())
        db.execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)", arrayOf(action, id))
}

// A finished cook removes empty lots from the pantry. Keep its intent
// across process death and rejected writes without storing another quantity
// or linking independent cooks. Normal cook links still group the whole meal.
internal fun SQLiteDatabase.markConsumed(id: String) {
    check(inTransaction())
    execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)", arrayOf("consumed:$id", id))
}

internal fun SQLiteDatabase.clearConsumption(id: String) {
    delete("sync_groups", "action=?", arrayOf("consumed:$id"))
}

internal fun SQLiteDatabase.consumedLots(): Set<String> =
    rawQuery("SELECT record FROM sync_groups WHERE action LIKE 'consumed:%'", null).use { rows ->
        buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
    }

internal class SyncGroupTooLarge : Exception()

internal data class SyncBatches<T>(val pages: List<List<T>>, val through: Long) {
    fun confirmed(db: SQLiteDatabase) {
        if (through > 0) db.delete("sync_groups", "seq<=?", arrayOf(through.toString()))
    }
}

// Keep overlapping edits, reviewed imports and duplicate grocery merges
// atomic. Prefer sending a recipe with all its dependents. A large plan
// may instead span requests, with the recipe created first or deleted last.
// Resolve the entire snapshot before the first write.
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
            if (version.type == CloudType.ShoppingItem && version.number("checked")?.toLong() != 1L) {
                val key = normalizeName(version.string("name")) to normalizeName(version.string("unit"))
                join(i, groceries.getOrPut(key) { i })
            }
        }
    }

    // Capture the indivisible components before combining recipe families.
    // A recipe reference alone does not make every meal one atomic action.
    val atomic = IntArray(rows.size, ::root)
    val dependencies = mutableMapOf<Int, MutableSet<Int>>()
    for ((i, row) in rows.withIndex()) {
        for (version in listOfNotNull(row, before[row.id])) {
            val recipe = positions[version.string("recipeUUID")] ?: continue
            if (rows[recipe].type != CloudType.Recipe || atomic[i] == atomic[recipe]) continue
            join(i, recipe)
            val removing = deleted(changes[recipe])
            val first = if (removing) atomic[i] else atomic[recipe]
            val last = if (removing) atomic[recipe] else atomic[i]
            dependencies.getOrPut(first) { mutableSetOf() }.add(last)
        }
    }

    fun fits(group: List<Int>) = group.size <= SYNC_BATCH_LIMIT &&
        group.sumOf { costs[it] } <= maxBytes &&
        group.mapNotNull { photos[it] }.toMap().values.sum() <= photoLimit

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
    fun append(group: List<Int>) {
        val cost = group.sumOf { costs[it] }
        val assets = group.mapNotNull { photos[it] }.toMap()
        if (indices.size + group.size > SYNC_BATCH_LIMIT || bytes + cost > maxBytes ||
            (staged + assets).values.sum() > photoLimit) flush()
        staged.putAll(assets)
        indices.addAll(group)
        bytes += cost
    }
    for (family in rows.indices.groupBy(::root).values) {
        if (fits(family)) {
            append(family)
            continue
        }
        val groups = family.groupBy { atomic[it] }
        if (groups.values.any { !fits(it) }) throw SyncGroupTooLarge()
        for (id in dependencyOrder(groups.keys, dependencies)) append(groups.getValue(id))
    }
    flush()
    return SyncBatches(pages, through)
}

// Order atomic groups, not individual rows. An offline cook may touch
// several recipes via the same ingredient. Never guess an order for a cycle.
private fun dependencyOrder(groups: Set<Int>, edges: Map<Int, Set<Int>>): List<Int> {
    val incoming = groups.associateWith { 0 }.toMutableMap()
    for (id in groups) for (child in edges[id].orEmpty())
        incoming[child] = incoming.getValue(child) + 1
    val order = groups.filterTo(mutableListOf()) { incoming[it] == 0 }
    var index = 0
    while (index < order.size) {
        for (child in edges[order[index++]].orEmpty()) {
            val count = incoming.getValue(child) - 1
            incoming[child] = count
            if (count == 0) order.add(child)
        }
    }
    if (order.size != groups.size) throw SyncGroupTooLarge()
    return order
}
