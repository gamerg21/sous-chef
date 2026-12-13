package com.georgevina.souschef

import android.database.sqlite.SQLiteDatabase
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

// A copied recipe may already have existed remotely. Keep its real server
// ID for meals and groceries added in later batches. Retain these mappings
// after deletion so another review cannot resurrect removed items.
internal fun SQLiteDatabase.addServerImports() {
    execSQL("""CREATE TABLE IF NOT EXISTS server_imports (
        copyId TEXT PRIMARY KEY NOT NULL, remoteId TEXT NOT NULL)""")
}

internal data class ImportEntry(
    val copyId: String, val kind: CloudType, val title: String, val remoteId: String?,
    val operation: String?, val photo: String?
)

internal data class ServerImportReview(
    val destination: ServerKey, val home: String, val revision: String,
    val entries: List<ImportEntry>, val remaining: Int, val skipped: Int,
    val missingRecipes: Int, val sharedLabels: Int
) {
    val matched get() = entries.count { it.remoteId != null }
    val added get() = entries.size - matched
    val images get() = entries.count { it.photo != null }
    val changes get() = entries.mapNotNull { row ->
        row.operation?.let { ServerChange(JSONObject(it), null, row.photo) }
    }

    fun links() = JSONObject().apply {
        entries.forEach { put(it.copyId, it.remoteId ?: JSONObject.NULL) }
    }
}

// The review reads a single server catalog. No local data goes to the
// server before confirmation. The mutation rechecks the catalog revision.
internal class ServerImport(private val local: KitchenStore, private val target: KitchenStore,
                            private val api: ServerWriter, private val home: ServerHome) {
    private val key = api.session.key(home)

    init {
        require(local.source == null && target.source == key && target.serverHome()?.id == home.id)
    }

    fun review(): ServerImportReview {
        if (target.readableDatabase.serverPending() != null ||
            serverChanges(target.serverBase(), target.serverRows()).isNotEmpty())
            throw ServerIssue("Sync your server kitchen before importing local items.")
        val catalog = api.rows(home, "companion:importPreview")
        require(catalog.getString("householdId") == home.id)
        val revision = catalog.required("revision")
        require(revision.matches(Regex("[0-9a-f]{64}")))
        val copied = target.readableDatabase.rawQuery("SELECT copyId, remoteId FROM server_imports WHERE copyId NOT LIKE 'community:%'", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }
        val claimed = copied.values.toSet()
        val recipes = mutableSetOf<String>()
        val foods = mutableSetOf<String>()
        val matches = mutableMapOf<List<String>, ArrayDeque<JSONObject>>()
        fun match(type: CloudType, name: String, vararg parts: String) =
            listOf(type.name, normalizeName(name)) + parts
        for (entry in catalog.rows("entries", 100_000) { it }) {
            val type = CloudType.valueOf(entry.getString("kind"))
            val name = entry.getString("name")
            val id = entry.id()
            val fields = when (type) {
                CloudType.Recipe -> {
                    recipes.add(id)
                    match(type, name)
                }
                CloudType.PantryItem -> {
                    foods.add(name)
                    match(type, name, entry.getString("location"), normalizeName(entry.getString("unit")))
                }
                CloudType.ShoppingItem -> match(type, name, entry.getBoolean("checked").toString())
                CloudType.PlannedMeal -> match(type, name, entry.getString("slot"), entry.getString("recipeId"))
                CloudType.PantryOutcome -> match(type, name, entry.getString("on"), entry.getString("outcome"),
                    (entry.opt("expiresOn") as? String).orEmpty())
            }
            if (id !in claimed) matches.getOrPut(fields) { ArrayDeque() }.addLast(entry)
        }
        val batch = mutableListOf<ImportEntry>()
        val linked = mutableMapOf<String, String>()
        val newRecipes = mutableSetOf<String>()
        var remaining = 0
        var skipped = 0
        var missingRecipes = 0
        var sharedLabels = 0
        var bodySize = 0L
        var photoSize = 0L
        val photos = mutableSetOf<String>()
        fun copyId(type: CloudType, id: String) =
            UUID.nameUUIDFromBytes("${key.database}:$type:$id".toByteArray()).toString().uppercase()

        fun offer(row: CloudRecord, name: String, fields: List<String>, link: String? = null): String? {
            copied[row.id]?.let { skipped++; return it }
            if (remaining > 0 || batch.size >= 180) { remaining++; return null }
            val existing = matches[fields]?.removeFirstOrNull()
            val photo = (row.fields["photo"] as? String)?.takeIf {
                existing == null || row.type == CloudType.Recipe && !existing.getBoolean("photo")
            }
            var skipLabel = false
            val op = if (existing != null && photo == null) null else {
                val args = if (existing == null) row.arguments() else JSONObject()
                val change = JSONObject().put("kind", row.type.name).put("localId", row.id)
                    .put("remoteId", existing?.id()).put("fields", args)
                if (existing == null) when (row.type) {
                    CloudType.Recipe -> change.put("favorite", row.number("favorited") == 1L)
                    CloudType.ShoppingItem -> {
                        args.put("source", row.string("sourceRaw"))
                        change.put("checked", row.number("checked") == 1L)
                    }
                    CloudType.PantryItem -> if (name in foods && args.has("nutritionPer100g")) {
                        args.remove("nutritionPer100g")
                        skipLabel = true
                    }
                    CloudType.PlannedMeal -> change.put("cooked", row.fields.containsKey("cookedAt"))
                    CloudType.PantryOutcome -> Unit
                }
                if (link in newRecipes) change.put("recipeLocalId", link)
                else if (link != null) args.put("recipeId", link)
                change.toString()
            }
            val bytes = (op?.toByteArray()?.size ?: 0) + 80L
            val image = if (photo == null || photo in photos) 0 else {
                val data = local.photos.read(photo) ?: throw ServerIssue("A local photo is missing. Check it before importing.")
                if (photoDigest(data) != photo) throw ServerIssue("A local photo changed. Review the import again.")
                PhotoCodec.decode(data, 200).recycle()
                data.size
            }
            if (bodySize + bytes > 900_000 || photoSize + image > 22_000_000) {
                if (batch.isEmpty()) throw ServerIssue("$name is too large for one server import.")
                remaining++
                return null
            }
            if (skipLabel) sharedLabels++
            bodySize += bytes
            photoSize += image
            if (photo != null) photos.add(photo)
            batch.add(ImportEntry(row.id, row.type, name, existing?.id(), op, photo))
            return existing?.id() ?: row.id
        }

        val localRecipes = local.recipes().associateBy { it.id }
        for (recipe in localRecipes.values.sortedBy { it.id }) {
            val type = CloudType.Recipe
            val id = copyId(type, recipe.id)
            val ref = offer(CloudRecords.recipe(recipe.copy(id = id)), recipe.title, match(type, recipe.title)) ?: continue
            if (ref == id) newRecipes.add(id)
            if (ref in newRecipes || ref in recipes) linked[recipe.id] = ref
        }
        for (item in local.items()) {
            val type = if (item.shopping) CloudType.ShoppingItem else CloudType.PantryItem
            val fields = if (item.shopping) match(type, item.name, item.checked.toString())
                else match(type, item.name, item.place.name.lowercase(), normalizeName(item.unit))
            val link = if (item.shopping) linked[item.recipeId] else null
            offer(CloudRecords.food(item.copy(id = copyId(type, item.id))), item.name, fields, link)
        }
        for (meal in local.meals()) {
            val type = CloudType.PlannedMeal
            val id = copyId(type, meal.id)
            if (id in copied) { skipped++; continue }
            if (remaining > 0) { remaining++; continue }
            val ref = linked[meal.recipeId]
            if (ref == null) { missingRecipes++; continue }
            val day = meal.day.toString()
            offer(CloudRecords.meal(meal.copy(id = id)), "${localRecipes.getValue(meal.recipeId).title} · $day · ${meal.slot.name}",
                match(type, day, meal.slot.name.lowercase(), ref), ref)
        }
        for (event in local.outcomes()) {
            val type = CloudType.PantryOutcome
            offer(CloudRecords.outcome(event.copy(id = copyId(type, event.id))), event.name,
                match(type, event.name, event.on.toString(), if (event.wasted) "wasted" else "used",
                    event.expires?.toString().orEmpty()))
        }
        return ServerImportReview(key, catalog.required("name"), revision, batch, remaining, skipped, missingRecipes, sharedLabels)
    }

    suspend fun confirm(expected: ServerImportReview, rules: Placement) {
        require(expected.destination == key && expected.entries.isNotEmpty())
        val current = review()
        if (current != expected) throw ServerIssue("The kitchen changed. Review the import again.")
        ServerSync(api, home).importLocal(local, target, current, rules)
    }
}

internal fun SQLiteDatabase.finishImportReceipt(request: JSONObject, results: JSONArray) {
    val links = rawQuery("SELECT snapshot FROM server_sent WHERE id='import'", null).use {
        check(it.moveToFirst())
        JSONObject(it.getString(0))
    }
    val ops = request.getJSONArray("changes")
    for (index in 0 until results.length()) {
        val result = results.getJSONObject(index)
        val op = ops.getJSONObject(index)
        val id = op.getString("localId")
        require(links.has(id) && result.getString("localId") == id && !result.getBoolean("merged"))
        require(links.isNull(id) || links.getString(id) == result.id())
        links.put(id, result.id())
    }
    for (id in links.keys()) {
        check(!links.isNull(id))
        execSQL("INSERT INTO server_imports VALUES (?,?)", arrayOf(id, links.getString(id)))
    }
}
