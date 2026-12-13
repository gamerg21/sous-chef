package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.security.MessageDigest
import java.time.LocalDate

// Every CloudKit identity + owner + zone has a separate cache. Only
// the selected cache participates in sync, including any approved copies.
internal data class HouseholdKey(
    val account: String,
    val owner: String,
    val zone: String,
    val shared: Boolean,
    val environment: String,
    val revision: Int = 0,
) : KitchenSource {
    init {
        require(revision >= 0 && (!shared || revision == 0))
        require(account.isNotBlank() && owner.isNotBlank() && owner != "_defaultOwner")
        require(shared == (owner != account))
        require(environment == "development" || environment == "production")
        require(zone == "Kitchen" || (environment == "development" && zone == "SousChefAndroidTest"))
    }

    override val database: String get() {
        val digest = MessageDigest.getInstance("SHA-256")
        listOf(environment, account, owner, zone, shared.toString()).forEach {
            require('\u0000' !in it)
            digest.update(it.toByteArray())
            digest.update(0)
        }
        val suffix = if (revision == 0) "" else "-$revision"
        return "household-" + digest.digest().joinToString("") { "%02x".format(it) } + suffix + ".db"
    }
}

data class PantryOutcome(
    val name: String,
    val wasted: Boolean,
    val on: LocalDate,
    val expires: LocalDate?,
    val id: String = newId(),
    val createdAt: Long = System.currentTimeMillis(),
)

// Each household (including a recreated owner's zone) has its own database.
// Earlier versions have no reliable confirmation time to backfill.
internal fun SQLiteDatabase.addCloudStatus() {
    execSQL("""CREATE TABLE IF NOT EXISTS cloud_status (
        id INTEGER PRIMARY KEY CHECK(id = 1), confirmed INTEGER NOT NULL)""")
}

internal fun SQLiteDatabase.addHouseholdRecords() {
    execSQL("ALTER TABLE food ADD COLUMN brand TEXT NOT NULL DEFAULT ''")
    execSQL("ALTER TABLE food ADD COLUMN category TEXT NOT NULL DEFAULT ''")
    execSQL("ALTER TABLE food ADD COLUMN barcode TEXT NOT NULL DEFAULT ''")
    execSQL("ALTER TABLE food ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'")
    execSQL("UPDATE food SET source = 'from-recipe' WHERE shopping = 1 AND recipeId IS NOT NULL")
    execSQL("""CREATE TABLE outcomes (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL,
        wasted INTEGER NOT NULL, day TEXT NOT NULL, expires TEXT, createdAt INTEGER NOT NULL)""")
    execSQL("""CREATE TABLE cloud_base (id TEXT PRIMARY KEY NOT NULL, type TEXT NOT NULL,
        tag TEXT NOT NULL, fields TEXT NOT NULL)""")
    execSQL("""CREATE TABLE cloud_attempt (id TEXT PRIMARY KEY NOT NULL, operation TEXT NOT NULL)""")
}

internal fun KitchenStore.recordOutcome(row: PantryOutcome) {
    writableDatabase.replaceOrThrow("outcomes", null, ContentValues().apply {
        put("id", row.id)
        put("name", row.name)
        put("wasted", row.wasted)
        put("day", row.on.toString())
        put("expires", row.expires?.toString())
        put("createdAt", row.createdAt)
    })
}

internal fun KitchenStore.outcomes() = readableDatabase.rawQuery(
    "SELECT name,wasted,day,expires,id,createdAt FROM outcomes ORDER BY day DESC,createdAt DESC", null
).use { cursor ->
    buildList {
        while (cursor.moveToNext()) add(PantryOutcome(cursor.getString(0), cursor.getInt(1) == 1,
            LocalDate.parse(cursor.getString(2)), cursor.getString(3)?.let(LocalDate::parse),
            cursor.getString(4), cursor.getLong(5)))
    }
}
