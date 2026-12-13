package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun newId() = UUID.randomUUID().toString().uppercase()

data class Ingredient(
    val name: String,
    val quantity: Double? = null,
    val unit: String = "",
    val note: String = "",
    val mappingLabel: String = "",
    val id: String = newId(),
) {
    val pantryName get() = mappingLabel.ifBlank { name }
    fun line(scale: Double = 1.0) = listOf(
        Units.amount(quantity?.times(scale), unit), name
    ).filter { it.isNotBlank() }.joinToString(" ") + if (note.isBlank()) "" else ", $note"
}

data class RecipeStep(val text: String, val id: String = newId())

data class Recipe(
    val id: String = newId(),
    val title: String = "",
    val summary: String = "",
    val servings: Int? = null,
    val totalTimeMinutes: Int? = null,
    val ingredients: List<Ingredient> = emptyList(),
    val steps: List<RecipeStep> = emptyList(),
    val tags: List<String> = emptyList(),
    val notes: String = "",
    val sourceURL: String = "",
    val favorited: Boolean = false,
    val lastCookedAt: Long? = null,
    val caloriesKcal: Double? = null,
    val proteinGrams: Double? = null,
    val carbsGrams: Double? = null,
    val fatGrams: Double? = null,
    val communityAuthor: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val photo: String? = null,
) {
    // Keep the display strings and any ingredient-to-pantry links untouched.
    internal fun searchText() = foldDiacritics(
        (listOf(title) + tags + ingredients.map { it.name }).joinToString("\n")
    )

    fun matches(query: String) = searchText().contains(foldDiacritics(query.trim()), ignoreCase = true)
}

// A rescued draft is a new recipe. Leave the other cook’s version, links,
// timers and meal history alone. Attribution and source stay with the text.
internal fun Recipe.independentCopy(newTitle: String): Recipe {
    val now = System.currentTimeMillis()
    return copy(id = newId(), title = newTitle.trim(), createdAt = now, updatedAt = now,
        lastCookedAt = null, favorited = false,
        ingredients = ingredients.map { it.copy(id = newId()) },
        steps = steps.map { it.copy(id = newId()) })
}

// Keep the same ingredient and step identities through edits, reordering and sync.
internal object RecipeCodec {
    private fun JSONObject.optionalDouble(key: String) = if (isNull(key)) null else getDouble(key)
    private fun JSONObject.optionalInt(key: String) = if (isNull(key)) null else getInt(key)
    private fun <T> JSONArray.read(convert: (JSONObject) -> T) = List(length()) { convert(getJSONObject(it)) }

    fun ingredients(rows: List<Ingredient>) = JSONArray().apply {
        for (line in rows) put(JSONObject().apply {
            put("id", line.id)
            put("name", line.name)
            put("quantity", line.quantity)
            put("unit", line.unit.ifBlank { null })
            put("note", line.note.ifBlank { null })
            put("mappingLabel", line.mappingLabel.ifBlank { null })
        })
    }

    fun steps(rows: List<RecipeStep>) = JSONArray().apply {
        for (step in rows) put(JSONObject().put("id", step.id).put("text", step.text))
    }

    fun encode(recipe: Recipe): String = with(recipe) {
        JSONObject().apply {
            put("id", id)
            put("title", title)
            put("summary", summary)
            put("photo", photo)
            put("servings", servings)
            put("totalTimeMinutes", totalTimeMinutes)
            put("ingredients", ingredients(ingredients))
            put("steps", steps(steps))
            put("tags", JSONArray(tags))
            put("notes", notes)
            put("sourceURL", sourceURL)
            put("favorited", favorited)
            put("lastCookedAt", lastCookedAt)
            put("caloriesKcal", caloriesKcal)
            put("proteinGrams", proteinGrams)
            put("carbsGrams", carbsGrams)
            put("fatGrams", fatGrams)
            put("communityAuthor", communityAuthor)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
        }.toString()
    }

    fun decode(text: String) = with(JSONObject(text)) {
        Recipe(
            id = getString("id"), title = getString("title"), photo = optString("photo").ifEmpty { null }, summary = optString("summary"),
            servings = optionalInt("servings"), totalTimeMinutes = optionalInt("totalTimeMinutes"),
            ingredients = getJSONArray("ingredients").read {
                Ingredient(it.getString("name"), it.optionalDouble("quantity"), it.optString("unit"),
                    it.optString("note"), it.optString("mappingLabel"), it.getString("id"))
            },
            steps = getJSONArray("steps").read { RecipeStep(it.getString("text"), it.getString("id")) },
            tags = getJSONArray("tags").let { rows -> List(rows.length()) { rows.getString(it) } },
            notes = optString("notes"), sourceURL = optString("sourceURL"), favorited = optBoolean("favorited"),
            lastCookedAt = if (isNull("lastCookedAt")) null else getLong("lastCookedAt"),
            caloriesKcal = optionalDouble("caloriesKcal"), proteinGrams = optionalDouble("proteinGrams"),
            carbsGrams = optionalDouble("carbsGrams"), fatGrams = optionalDouble("fatGrams"),
            communityAuthor = optString("communityAuthor"), createdAt = getLong("createdAt"), updatedAt = getLong("updatedAt"),
        )
    }
}

internal fun SQLiteDatabase.createRecipeTable() {
    execSQL("CREATE TABLE recipes (id TEXT PRIMARY KEY NOT NULL, createdAt INTEGER NOT NULL, data TEXT NOT NULL)")
}

internal fun KitchenStore.recipes() = readableDatabase.rawQuery(
    "SELECT data FROM recipes ORDER BY createdAt DESC, id", null
).use { cursor ->
    buildList { while (cursor.moveToNext()) add(RecipeCodec.decode(cursor.getString(0))) }
}

internal fun KitchenStore.saveRecipe(recipe: Recipe) {
    require(recipe.title.isNotBlank())
    require(recipe.ingredients.all { it.name.isNotBlank() && (it.quantity == null || it.quantity.isFinite() && it.quantity > 0) })
    require(recipe.steps.all { it.text.isNotBlank() })
    val values = ContentValues().apply {
        put("id", recipe.id)
        put("createdAt", recipe.createdAt)
        put("data", RecipeCodec.encode(recipe.copy(title = recipe.title.trim())))
    }
    if (writableDatabase.update("recipes", values, "id = ?", arrayOf(recipe.id)) == 0)
        writableDatabase.insertOrThrow("recipes", null, values)
}

internal fun KitchenStore.storedRecipe(id: String) =
    readableDatabase.rawQuery("SELECT data FROM recipes WHERE id = ?", arrayOf(id)).use {
        if (it.moveToFirst()) RecipeCodec.decode(it.getString(0)) else null
    }

// The editor owns a snapshot. Never recreate a deleted recipe or overwrite a newer copy.
internal fun KitchenStore.saveRecipeEdit(before: Recipe?, after: Recipe) = writableDatabase.transaction {
    if (storedRecipe(after.id) != before) throw StalePlan()
    photos.attach(after.photo)
    saveRecipe(after)
    val session = editableCook()
    if (before != null && session?.recipeId == after.id) adjustCooking(session, before, after)
}

internal fun KitchenStore.removeRecipe(id: String) {
    writableDatabase.transaction {
        delete("meals", "recipeId = ?", arrayOf(id))
        delete("recipes", "id = ?", arrayOf(id))
    }
}
