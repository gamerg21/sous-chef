package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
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
    val keep get() = (serverToken != null && (added == null || showing)) ||
        (added == null && (page > 1 || gathered.isNotEmpty() || timers.isNotEmpty()))
    fun active(now: Long) = serverToken != null && added == null || now - maxOf(touchedAt, timers.maxOfOrNull { it.ends } ?: touchedAt) <= 12 * 60 * 60 * 1000L
}

// Pages are positional in SQLite, but a step keeps its ID across edits.
internal fun CookSession.afterEditing(before: Recipe, after: Recipe): CookSession {
    val positions = after.steps.mapIndexed { index, step -> step.id to index }.toMap()
    fun destination(index: Int) = before.steps.getOrNull(index)?.let { positions[it.id] }
    val nextPage = when {
        page <= 0 -> 0
        page > before.steps.size -> after.steps.size + 1
        else -> destination(page - 1)?.plus(1) ?: minOf(page, after.steps.size)
    }
    return copy(page = nextPage, gathered = gathered.intersect(after.ingredients.map { it.id }.toSet()),
        timers = timers.map { timer ->
            val index = timer.customStep?.let(::destination)
            if (index == null) timer else timer.copy(customStep = index)
        })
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

internal fun KitchenStore.updateSession(next: CookSession?) {
    if (next == null || (!next.showing && !next.keep)) {
        writableDatabase.delete("cook", null, null)
        return
    }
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
