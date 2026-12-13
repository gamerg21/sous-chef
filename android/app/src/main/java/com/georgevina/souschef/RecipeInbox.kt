package com.georgevina.souschef

import android.content.Intent
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction

// Input only. Never deserialize a recipe ID, asset, share URL or other
// CloudKit metadata from the sending app.
data class SharedRecipe(val id: String, val text: String) {
    val link: String? get() = text.sharedLink()
}

private val webLink = Regex("""(?i)https?://[^\s<>"]+""")

private fun String.sharedLink(): String? {
    if (length > 4096 || startsWith('{') || startsWith('[') || lineSequence().take(3).count() > 2) return null
    return webLink.findAll(this).take(2).singleOrNull()?.value
}

internal data class IncomingRecipe(val kitchen: String, val text: String)
internal data class ShareRoute(val kitchen: String, val inputId: String, val recipeId: String?)

// Match iOS pageKey without fetching the URL. Keep path case, segment boundaries,
// query order and repeated parameters. Recipe sites may use these to select a dish.
internal data class RecipePage(val host: String, val path: List<String>, val query: List<String>)

internal fun String.recipePage(): RecipePage? {
    val url = RecipeWeb.link(this) ?: return null
    val query = url.encodedQuery.orEmpty().split('&').filterNot {
        val name = android.net.Uri.decode(it.substringBefore('=')).lowercase()
        it.isEmpty() || name.startsWith("utm_") || name == "fbclid" || name == "gclid"
    }
    return RecipePage(url.host.removePrefix("www."), url.pathSegments.dropLastWhile { it.isEmpty() }, query)
}

internal fun Intent.recipeInput(): String? {
    if (action != Intent.ACTION_SEND || type !in setOf("text/plain", "text/uri-list", "application/ld+json", "application/json"))
        return null
    return runCatching {
        val single = clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)
        val raw = getCharSequenceExtra(Intent.EXTRA_TEXT) ?: single?.text
            ?: single?.uri?.toString()?.takeIf {
                (type == "text/uri-list" || type == "text/plain") && RecipeWeb.link(it) != null
            }
        raw?.takeIf { it.length <= MAX_RECIPE_INPUT }?.toString()?.trim()?.takeIf { it.isNotEmpty() && '\u0000' !in it }
    }.getOrNull()
}

internal fun SQLiteDatabase.addRecipeInbox() {
    execSQL("CREATE TABLE recipe_inbox (id TEXT PRIMARY KEY NOT NULL, input TEXT NOT NULL UNIQUE)")
}

internal fun KitchenStore.enqueueRecipe(text: String): Boolean = writableDatabase.transaction {
    require(text.isNotBlank() && text.length <= MAX_RECIPE_INPUT)
    val page = text.sharedLink()?.recipePage()
    rawQuery("SELECT input FROM recipe_inbox", null).use { rows ->
        while (rows.moveToNext()) {
            val queued = rows.getString(0)
            if (queued == text || page != null && queued.sharedLink()?.recipePage() == page)
                return@transaction true
        }
        if (rows.count >= 12) return@transaction false
    }
    execSQL("INSERT INTO recipe_inbox VALUES (?,?)", arrayOf(newId(), text))
    true
}

internal fun KitchenStore.nextImport(): SharedRecipe? =
    readableDatabase.rawQuery("SELECT id,input FROM recipe_inbox ORDER BY rowid LIMIT 1", null).use {
        if (it.moveToFirst()) SharedRecipe(it.getString(0), it.getString(1)) else null
    }

// Recheck the queue and library together in case a second writer has
// removed either row since the activity last loaded this kitchen.
internal fun KitchenStore.resolveShare(input: SharedRecipe): String? = writableDatabase.transaction {
    val page = input.link?.recipePage() ?: return@transaction null
    if (nextImport() != input) return@transaction null
    rawQuery("SELECT id,data FROM recipes ORDER BY createdAt DESC, id", null).use { rows ->
        while (rows.moveToNext()) {
            val source = org.json.JSONObject(rows.getString(1)).optString("sourceURL")
            if (source.recipePage() == page) {
                finishImport(input.id)
                return@transaction rows.getString(0)
            }
        }
    }
    null
}

internal fun KitchenStore.finishImport(id: String) {
    if (writableDatabase.delete("recipe_inbox",
            "id=? AND rowid=(SELECT min(rowid) FROM recipe_inbox)", arrayOf(id)) != 1)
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
