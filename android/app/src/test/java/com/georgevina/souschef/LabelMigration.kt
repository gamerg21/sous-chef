package com.georgevina.souschef

import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction

// Reconstruct the populated pre-label layout for upgrade fixtures. The SQLite
// version used by the tests predates ALTER TABLE DROP COLUMN.
internal fun SQLiteDatabase.beforeLabels() = transaction {
    val columns = rawQuery("PRAGMA table_info(food)", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
    }.filterNot { it in listOf("nutritionJSON", "foodFactsJSON") }.joinToString()
    val schema = rawQuery("SELECT sql FROM sqlite_master WHERE type='table' AND name='food'", null)
        .use { it.moveToFirst(); it.getString(0) }
        .replace(Regex(""",\s*(nutritionJSON|foodFactsJSON) TEXT"""), "")
    execSQL("ALTER TABLE food RENAME TO populated_food")
    execSQL(schema)
    execSQL("INSERT INTO food ($columns) SELECT $columns FROM populated_food")
    execSQL("DROP TABLE populated_food")
}
