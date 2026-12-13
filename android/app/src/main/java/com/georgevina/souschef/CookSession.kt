package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import org.json.JSONArray

data class CookSession(
    val recipeId: String,
    val scale: Double,
    val page: Int = 0,
    val gathered: Set<String> = emptySet(),
    val addMissing: Boolean = true,
    val showing: Boolean = true,
    val touchedAt: Long = System.currentTimeMillis(),
    val mealId: String? = null,
    val timers: List<CookTimer> = emptyList(),
    // A non-null result means the pantry transaction has already committed.
    val added: Int? = null,
    // Links this session to the durable server request, even after a restart.
    val serverToken: String? = null,
) {
    // A persisted pause already earned its place. A household edit can move it
    // back to step one, which on its own would not qualify for a new pause.
    val keep get() = (!showing && added == null) || worthPausing
    val worthPausing get() = (serverToken != null && (added == null || showing)) ||
        (added == null && (page > 1 || gathered.isNotEmpty() || timers.isNotEmpty()))
    fun active(now: Long) = serverToken != null && added == null || now - maxOf(touchedAt, timers.maxOfOrNull { it.ends } ?: touchedAt) <= 12 * 60 * 60 * 1000L
}

// CloudKit keeps line IDs. The companion API replaces child rows on edit,
// so fall back only to exact values that occur once on both sides.
private fun <T> matchedRows(
    before: List<T>, after: List<T>, allowReplacement: Boolean, id: (T) -> String, content: (T) -> T
): Map<String, Int> {
    val positions = after.mapIndexed { index, row -> id(row) to index }.toMap()
    if (!allowReplacement || before.all { id(it) in positions }) return positions
    val oldIds = before.mapTo(mutableSetOf(), id)
    val counts = before.groupingBy(content).eachCount()
    val candidates = after.indices.groupBy { content(after[it]) }
    val result = positions.toMutableMap()
    for (row in before) {
        if (id(row) in positions) continue
        val value = content(row)
        val index = candidates[value]?.singleOrNull() ?: continue
        if (counts[value] == 1 && id(after[index]) !in oldIds) result[id(row)] = index
    }
    return result
}

// Pages are positional in SQLite, but a step keeps its ID across edits.
internal fun CookSession.afterEditing(before: Recipe, after: Recipe, companion: Boolean = false): CookSession {
    val positions = matchedRows(before.steps, after.steps, companion, RecipeStep::id) { it.copy(id = "") }
    val ingredients = matchedRows(before.ingredients, after.ingredients, companion, Ingredient::id) { it.copy(id = "") }
    fun destination(index: Int) = before.steps.getOrNull(index)?.let { positions[it.id] }
    val nextPage = when {
        page <= 0 -> 0
        page > before.steps.size -> after.steps.size + 1
        else -> destination(page - 1)?.plus(1) ?: minOf(page, after.steps.size)
    }
    return copy(page = nextPage, gathered = gathered.mapNotNullTo(mutableSetOf()) { old ->
        ingredients[old]?.let { after.ingredients[it].id }
    }, timers = timers.map { timer ->
        // Preserve the deadline and identity even when the original step
        // disappears. Detached timers remain in the strip across later edits.
        val number = timer.label.removePrefix("Step ").toIntOrNull()
        val generated = timer.customStep == null || timer.defaultLabel
        val label = if (generated && number != null && timer.label == "Step $number") {
            destination(number - 1)?.let { "Step ${it + 1}" } ?: "Removed step $number"
        } else timer.label
        timer.copy(label = label, customStep = timer.customStep?.let { destination(it) ?: after.steps.size })
    })
}

// Run once in the same transaction, after all recipe and meal rows have
// landed. Row order within a snapshot must not affect the portion count.
internal fun KitchenStore.refreshCooking(local: Map<String, CloudRecord>) {
    val current = editableCook() ?: return
    val before = local[current.recipeId]?.let(CloudRecords::toRecipe) ?: return
    val after = storedRecipe(current.recipeId) ?: return
    adjustCooking(current, before, after, companion = source is ServerKey)
}

internal fun KitchenStore.editableCook() = cookSession()?.takeIf { it.added == null && it.serverToken == null }

internal fun KitchenStore.adjustCooking(
    current: CookSession, before: Recipe, after: Recipe, companion: Boolean = false
) {
    val moved = if (before == after) current else current.afterEditing(before, after, companion)
    // Keep the link when another device removes or finishes this meal. The
    // finish screen must not turn it into an unrelated second deduction.
    val meal = current.mealId?.let { id ->
        meals().find { it.id == id && it.recipeId == after.id && it.cookedAt == null }
    }
    val next = if (meal == null) moved else moved.copy(scale = meal.scale(after))
    if (next != current) persistSession(next)
}

internal fun SQLiteDatabase.createCookTable() {
    execSQL("""CREATE TABLE cook (id INTEGER PRIMARY KEY CHECK(id=1), recipeId TEXT NOT NULL,
        scale REAL NOT NULL, page INTEGER NOT NULL, gathered TEXT NOT NULL, addMissing INTEGER NOT NULL,
        showing INTEGER NOT NULL, touchedAt INTEGER NOT NULL)""")
    execSQL("""CREATE TRIGGER clear_cook AFTER DELETE ON recipes
        BEGIN DELETE FROM cook WHERE recipeId = OLD.id; END""")
}

internal fun SQLiteDatabase.addCookTimers() {
    execSQL("ALTER TABLE cook ADD COLUMN timers TEXT NOT NULL DEFAULT '[]'")
    execSQL("ALTER TABLE cook ADD COLUMN added INTEGER")
}

internal fun SQLiteDatabase.addServerCookToken() {
    val existing = rawQuery("PRAGMA table_info(cook)", null).use { c ->
        generateSequence { if (c.moveToNext()) c.getString(1) else null }.toSet()
    }
    if (existing.isNotEmpty() && "serverToken" !in existing) execSQL("ALTER TABLE cook ADD COLUMN serverToken TEXT")
}

internal fun KitchenStore.cookSession(now: Long = System.currentTimeMillis()) = readableDatabase.rawQuery(
    "SELECT recipeId,scale,page,gathered,addMissing,showing,touchedAt,mealId,timers,added,serverToken FROM cook", null
).use { cursor ->
    if (!cursor.moveToFirst()) return@use null
    val ids = JSONArray(cursor.getString(3))
    CookSession(cursor.getString(0), cursor.getDouble(1), cursor.getInt(2),
        List(ids.length()) { ids.getString(it) }.toSet(), cursor.getInt(4) == 1,
        cursor.getInt(5) == 1, cursor.getLong(6), cursor.getString(7),
        CookTimer.decode(cursor.getString(8)), if (cursor.isNull(9)) null else cursor.getInt(9), cursor.getString(10)).takeIf { it.active(now) }
}

// Compare and write under one lock. A late pager, timer or close callback
// cannot overwrite a different cook or revive one that already finished.
internal fun KitchenStore.saveCookProgress(reviewed: KitchenState, next: CookSession?) {
    writableDatabase.transaction {
        val previous = reviewed.session
        val now = System.currentTimeMillis()
        val current = cookSession(now)
        if (reviewed.selected != scopeId || current != previous?.takeIf { it.active(now) } ||
            previous != null && current == null && next != null) throw StalePlan()
        // A server receipt belongs to the exact dish, meal and scale sent.
        // Resuming, paging and managing timers must keep that link intact.
        if (serverCookState() != ServerCookState.None &&
            (current?.serverToken == null || next == null || next.serverToken != current.serverToken ||
                next.recipeId != current.recipeId || next.mealId != current.mealId ||
                next.scale != current.scale || next.added != current.added ||
                next.addMissing != current.addMissing)) throw StalePlan()
        if (next != null) {
            // Even if the session stayed on the same page, a step or its
            // ingredients may have changed underneath the next timer tap.
            val recipe = reviewed.recipes.find { it.id == next.recipeId } ?: throw StalePlan()
            if (storedRecipe(next.recipeId) != recipe) throw StalePlan()
            if (next.mealId != null && next.mealId != current?.mealId) {
                val meal = reviewed.meals.find { it.id == next.mealId } ?: throw StalePlan()
                if (meal.recipeId != recipe.id || meal.cookedAt != null || meal.scale(recipe) != next.scale ||
                    meals().none { it == meal }) throw StalePlan()
            }
        }
        updateSession(next?.copy(touchedAt = now))
    }
}

internal fun KitchenStore.updateSession(next: CookSession?) {
    if (next == null || (!next.showing && !next.worthPausing)) {
        writableDatabase.delete("cook", null, null)
        return
    }
    persistSession(next)
}

private fun KitchenStore.persistSession(next: CookSession) {
    writableDatabase.replaceOrThrow("cook", null, ContentValues().apply {
        put("id", 1)
        put("recipeId", next.recipeId)
        put("mealId", next.mealId)
        put("scale", next.scale)
        put("page", next.page)
        put("gathered", JSONArray(next.gathered).toString())
        put("addMissing", next.addMissing)
        put("showing", next.showing)
        put("touchedAt", next.touchedAt)
        put("timers", CookTimer.encode(next.timers))
        put("added", next.added)
        put("serverToken", next.serverToken)
    })
}
