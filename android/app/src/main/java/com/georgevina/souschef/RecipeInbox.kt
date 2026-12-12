package com.georgevina.souschef

import android.content.Intent
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction

// Input only. Never deserialize a recipe ID, asset, share URL or other
// CloudKit metadata from the sending app.
data class SharedRecipe(val id: String, val text: String) {
    val link: String? get() {
        if (text.length > 4096 || text.startsWith('{') || text.startsWith('[') || text.lines().size > 2) return null
        return Regex("""(?i)https?://[^\s<>"]+""").findAll(text).take(2).singleOrNull()?.value
    }
}

internal fun Intent.recipeInput(): String? {
    if (action != Intent.ACTION_SEND || type !in setOf("text/plain", "text/uri-list", "application/ld+json", "application/json"))
        return null
    return runCatching {
        val raw = getCharSequenceExtra(Intent.EXTRA_TEXT) ?: clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text
        raw?.takeIf { it.length <= MAX_RECIPE_INPUT }?.toString()?.trim()?.takeIf { it.isNotEmpty() && '\u0000' !in it }
    }.getOrNull()
}

internal fun SQLiteDatabase.addRecipeInbox() {
    execSQL("CREATE TABLE recipe_inbox (id TEXT PRIMARY KEY NOT NULL, input TEXT NOT NULL UNIQUE)")
}

internal fun KitchenStore.enqueueRecipe(text: String): Boolean = writableDatabase.transaction {
    require(text.isNotBlank() && text.length <= MAX_RECIPE_INPUT)
    val exists = rawQuery("SELECT 1 FROM recipe_inbox WHERE input=?", arrayOf(text)).use { it.moveToFirst() }
    if (!exists) {
        if (rawQuery("SELECT count(*) FROM recipe_inbox", null).use { it.moveToFirst(); it.getInt(0) } >= 12)
            return@transaction false
        execSQL("INSERT INTO recipe_inbox VALUES (?,?)", arrayOf(newId(), text))
    }
    true
}

internal fun KitchenStore.nextImport(): SharedRecipe? =
    readableDatabase.rawQuery("SELECT id,input FROM recipe_inbox ORDER BY rowid LIMIT 1", null).use {
        if (it.moveToFirst()) SharedRecipe(it.getString(0), it.getString(1)) else null
    }

internal fun KitchenStore.finishImport(id: String) {
    if (writableDatabase.delete("recipe_inbox", "id=?", arrayOf(id)) != 1)
        throw SQLException("Shared recipe already handled")
}

// Include inbox removal in the same commit. If the insert fails the input
// remains available, and a second tap cannot create another copy.
internal fun KitchenStore.importRecipe(recipe: Recipe, sharedId: String?) {
    writableDatabase.transaction {
        if (sharedId != null) finishImport(sharedId)
        if (rawQuery("SELECT 1 FROM recipes WHERE id=?", arrayOf(recipe.id)).use { it.moveToFirst() })
            throw SQLException("Recipe already exists")
        photos.attach(recipe.photo)
        saveRecipe(recipe.copy(updatedAt = System.currentTimeMillis()))
    }
}
