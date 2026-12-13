package com.georgevina.souschef

import android.util.JsonReader
import android.util.JsonToken
import androidx.core.database.sqlite.transaction
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.util.Base64

// Detaching keeps the database filename but changes the sharing boundary.
internal val KitchenState.backupScope get() = if (offline) "offline:$selected" else selected
internal val KitchenStore.backupScope get() = if (source is OfflineKitchen) "offline:$scopeId" else scopeId

internal fun recipeCount(n: Int) = if (n == 1) "1 recipe" else "$n recipes"

// Portable recipe data only. Never deserialize database IDs, membership,
// inventory mappings or publication links from an external document.
internal object RecipeBackup {
    fun write(recipes: List<Recipe>, output: OutputStream, photo: (String) -> ByteArray?): Int {
        var omitted = 0
        output.bufferedWriter().use { writer ->
            writer.write("""{"recipes":[""")
            for ((index, recipe) in recipes.sortedBy { it.createdAt }.withIndex()) {
                if (index > 0) writer.write(",")
                val record = portable(recipe)
                recipe.photo?.let { digest ->
                    val bytes = photo(digest)?.let { original ->
                        try {
                            val bitmap = PhotoCodec.decode(original, 1024)
                            try { PhotoCodec.encode(bitmap, maxSide = 1024, maxBytes = 499_999) }
                            finally { bitmap.recycle() }
                        } catch (_: IllegalArgumentException) { null }
                    }
                    if (bytes == null) omitted++
                    else record.put("photoDataUrl", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes))
                }
                writer.write(record.toString())
            }
            writer.write("]}")
        }
        return omitted
    }

    private fun portable(recipe: Recipe) = with(recipe) {
        JSONObject().apply {
            put("title", title)
            put("description", summary.ifBlank { null })
            put("tags", JSONArray(tags))
            put("servings", servings)
            put("totalTimeMinutes", totalTimeMinutes)
            put("caloriesKcal", caloriesKcal)
            put("proteinGrams", proteinGrams)
            put("carbsGrams", carbsGrams)
            put("fatGrams", fatGrams)
            put("sourceUrl", sourceURL.ifBlank { null })
            put("notes", notes.ifBlank { null })
            put("ingredients", JSONArray(ingredients.map { line ->
                JSONObject().put("name", line.name).put("quantity", line.quantity)
                    .put("unit", line.unit.ifBlank { null }).put("note", line.note.ifBlank { null })
            }))
            put("steps", JSONArray(steps.map { it.text }))
        }
    }

    // Bound each entry before JsonReader allocates a string, even for unknown
    // fields. Photos are decoded one at a time, never as a whole JSON tree.
    private class Limited(input: InputStream) : FilterReader(InputStreamReader(input, Charsets.UTF_8.newDecoder())) {
        private var total = 0L
        var entry = 0
        override fun read(buf: CharArray, off: Int, len: Int): Int {
            val count = super.read(buf, off, len)
            if (count > 0) {
                entry += count
                total += count
                require(entry <= 1_600_000 && total <= 400_000_000)
            }
            return count
        }
    }

    fun review(scope: String, input: InputStream, cache: File): RecipeBackupReview {
        val result = RecipeBackupReview(scope)
        try {
            val limited = Limited(input)
            JsonReader(limited).use { reader ->
                var found = false
                fun recipes() {
                    require(!found)
                    found = true
                    reader.beginArray()
                    var index = 0
                    while (reader.hasNext()) {
                        if (++index <= 500 && reader.peek() == JsonToken.BEGIN_OBJECT) {
                            var tokens = 20_000
                            fun value(depth: Int): Any {
                                require(depth <= 24 && --tokens >= 0)
                                return when (reader.peek()) {
                                    JsonToken.BEGIN_OBJECT -> JSONObject().apply {
                                        reader.beginObject()
                                        while (reader.hasNext()) put(reader.nextName(), value(depth + 1))
                                        reader.endObject()
                                    }
                                    JsonToken.BEGIN_ARRAY -> JSONArray().apply {
                                        reader.beginArray()
                                        while (reader.hasNext()) put(value(depth + 1))
                                        reader.endArray()
                                    }
                                    JsonToken.STRING -> reader.nextString()
                                    JsonToken.NUMBER -> reader.nextDouble()
                                    JsonToken.BOOLEAN -> reader.nextBoolean()
                                    JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
                                    else -> error("Invalid entry")
                                }
                            }
                            result.add(value(0) as JSONObject, cache)
                        } else {
                            reader.skipValue()
                            result.skipped++
                        }
                        limited.entry = 0
                    }
                    reader.endArray()
                }
                if (reader.peek() == JsonToken.BEGIN_ARRAY) recipes()
                else {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        if (reader.nextName() == "recipes") recipes() else reader.skipValue()
                    }
                    reader.endObject()
                }
                require(found && reader.peek() == JsonToken.END_DOCUMENT)
            }
            return result
        } catch (error: Exception) {
            result.close()
            throw error
        }
    }
}

internal class RecipeBackupReview(val scope: String) : Closeable {
    private val rows = mutableListOf<Recipe>()
    val count get() = rows.size
    val titles get() = rows.take(3).map { it.title.take(80) }
    var skipped = 0
    var missingPhotos = 0
        private set
    var trimmed = 0
        private set
    private var textSize = 0
    private var images: RandomAccessFile? = null
    private var closed = false

    private fun JSONObject.text(key: String) = (opt(key) as? String).orEmpty()
    private fun JSONObject.number(key: String) = (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun JSONObject.positiveInt(key: String) =
        number(key)?.takeIf { it >= 1 && it <= Int.MAX_VALUE }?.toInt()
    private fun JSONObject.lines(key: String): List<Any> {
        val list = optJSONArray(key) ?: return emptyList()
        if (list.length() > 200) trimmed += list.length() - 200
        return List(minOf(list.length(), 200)) { list.get(it) }
    }

    internal fun add(item: JSONObject, cache: File) = with(item) {
        val title = text("title").trim()
        if (title.isEmpty()) {
            skipped++
            return@with
        }
        val tags = optJSONArray("tags") ?: JSONArray()
        require(tags.length() <= 2000)
        val recipe = Recipe(
            title = title, summary = text("description"), notes = text("notes"), sourceURL = text("sourceUrl"),
            tags = List(tags.length()) { tags.get(it) }.filterIsInstance<String>(),
            servings = positiveInt("servings"), totalTimeMinutes = positiveInt("totalTimeMinutes"),
            caloriesKcal = number("caloriesKcal"), proteinGrams = number("proteinGrams"),
            carbsGrams = number("carbsGrams"), fatGrams = number("fatGrams"),
            ingredients = lines("ingredients").mapNotNull { line ->
                when (line) {
                    is String -> RecipeText.parseIngredient(line.also { require(it.length <= 16_000) })
                    is JSONObject -> Ingredient(line.text("name").trim(), line.number("quantity"),
                        line.text("unit"), line.text("note"))
                    else -> null
                }?.takeIf { it.name.isNotBlank() }?.let {
                    it.copy(quantity = it.quantity?.takeIf { amount -> amount.isFinite() && amount > 0 })
                }
            },
            steps = lines("steps").mapNotNull { line ->
                ((line as? String) ?: (line as? JSONObject)?.text("text"))
                    ?.takeIf { it.isNotBlank() }?.let { RecipeStep(it) }
            }
        )
        val size = RecipeCodec.encode(recipe).length
        textSize += size
        require(size <= 128_000 && textSize <= 8_000_000)
        val image = text("photoDataUrl").takeIf { it.isNotEmpty() }?.let { picture(it, cache) }
        rows.add(recipe.copy(photo = image))
    }

    private fun picture(url: String, cache: File): String? {
        val bytes = try {
            require(url.length <= 750_000 && url.substringBefore(',') in listOf(
                "data:image/jpeg;base64", "data:image/png;base64", "data:image/webp;base64", "data:image/gif;base64"))
            val decoded = Base64.getDecoder().decode(url.substringAfter(','))
            PhotoCodec.fromStream(decoded.inputStream(), cache)
        } catch (_: IllegalArgumentException) {
            missingPhotos++
            return null
        }
        // Keep only the reviewed bytes. Unlink immediately so cancellation,
        // process death and provider changes cannot leave a second backup.
        val file = images ?: File.createTempFile("recipe-review-", ".tmp", cache).let { path ->
            RandomAccessFile(path, "rw").also {
                images = it
                check(path.delete())
            }
        }
        file.writeInt(bytes.size)
        file.write(bytes)
        return photoDigest(bytes)
    }

    fun applyTo(store: KitchenStore) {
        check(!closed && store.backupScope == scope && count > 0)
        store.writableDatabase.transaction {
            images?.seek(0)
            for (recipe in rows) {
                recipe.photo?.let { digest ->
                    val file = checkNotNull(images)
                    val bytes = ByteArray(file.readInt()).also { file.readFully(it) }
                    check(store.photos.stage(bytes) == digest)
                    store.photos.attach(digest)
                }
                store.saveRecipe(recipe)
            }
        }
        close()
    }

    override fun close() {
        closed = true
        try { images?.close() } catch (_: IOException) { /* Unlinked scratch file. */ }
        images = null
    }
}
