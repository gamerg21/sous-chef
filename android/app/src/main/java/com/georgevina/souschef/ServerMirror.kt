package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import org.json.JSONObject
import org.json.JSONArray

internal fun SQLiteDatabase.addServerRecords() {
    execSQL("""CREATE TABLE IF NOT EXISTS server_base (
        id TEXT PRIMARY KEY NOT NULL, remoteId TEXT NOT NULL, fields TEXT NOT NULL, received INTEGER NOT NULL)""")
    execSQL("""CREATE TABLE IF NOT EXISTS server_refresh (singleton INTEGER PRIMARY KEY CHECK (singleton=1),
        received INTEGER NOT NULL, homeId TEXT NOT NULL, name TEXT NOT NULL, role TEXT NOT NULL)""")
}

internal fun KitchenStore.lastServerRefresh(): Long? =
    readableDatabase.rawQuery("SELECT received FROM server_refresh", null).use { if (it.moveToFirst()) it.getLong(0) else null }

internal fun KitchenStore.serverHome(): ServerHome? =
    readableDatabase.rawQuery("SELECT homeId,name,role FROM server_refresh", null).use {
        if (it.moveToFirst()) ServerHome(it.getString(0), it.getString(1), it.getString(2), false) else null
    }

private fun JSONObject.stringOrEmpty(key: String) = (opt(key) as? String).orEmpty()
private fun JSONObject.day(key: String) = if (isNull(key)) null else LocalDate.parse(getString(key))
private fun LocalDate.millis() = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
private fun JSONObject.finite(key: String) = if (isNull(key)) null else getDouble(key).also { require(it.isFinite()) }
private fun JSONObject.positive(key: String) = finite(key)?.toInt()?.also { require(it > 0) }

// The web API uses table-prefixed IDs. Keep the original alongside a stable
// Android UUID so meals and groceries refer to the same recipes on every pull.
private fun serverUuid(type: String, id: String) =
    UUID.nameUUIDFromBytes("souschef-server/$type/$id".toByteArray()).toString().uppercase()

private fun JSONObject.serverIngredients() = rows("ingredients", 2000) {
    Ingredient(it.required("name", 4096), it.finite("quantity"), it.stringOrEmpty("unit"),
        it.stringOrEmpty("note"), it.optJSONObject("mapping")?.stringOrEmpty("inventoryItemLabel").orEmpty(),
        serverUuid("ingredient", it.id()))
}

private fun JSONObject.serverSteps() = rows("steps", 2000) {
    RecipeStep(it.required("text", 65_536), serverUuid("step", it.id()))
}

// Older companion servers cannot compare a list during commit. Check the
// same normalized fields used by a download before sending the first page.
internal fun ServerBase.matchesRecipeLists(download: JSONObject, expected: JSONObject): Boolean {
    val current = CloudRecords.toRecipe(row).copy(
        ingredients = download.serverIngredients(), steps = download.serverSteps())
    val args = CloudRecords.recipe(current).arguments()
    return expected.keys().asSequence().all { args.getJSONArray(it).toString() == expected.getJSONArray(it).toString() }
}

// Compare the same six editable fields on download, older-server
// preflight and atomic checkout. Keep server IDs and local dates out.
internal fun CloudRecord.expectedGrocery(): JSONObject {
    require(type == CloudType.ShoppingItem)
    return JSONObject().put("name", string("name").trim()).put("unit", string("unit").trim())
        .put("quantity", number("quantity") ?: JSONObject.NULL).put("checked", number("checked") == 1L)
        .put("category", string("category")).put("note", string("note"))
}

internal fun CloudRecord.matchesGrocery(row: JSONObject): Boolean =
    string("name").trim() == row.required("name", 4096).trim() &&
        string("unit").trim() == row.stringOrEmpty("unit").trim() &&
        number("quantity")?.toDouble() == row.finite("quantity") &&
        (number("checked") == 1L) == row.getBoolean("checked") &&
        string("category") == row.stringOrEmpty("category").ifBlank { "" } &&
        string("note") == row.stringOrEmpty("note").ifBlank { "" }

internal class ServerMirror(private val api: ServerReader, private val home: ServerHome) {
    private val key = api.session.key(home)

    fun refresh(store: KitchenStore, rules: Placement, now: Long = System.currentTimeMillis(), prune: Boolean = false) {
        stage(store, rules, now, prune).invoke()
    }

    fun stage(store: KitchenStore, rules: Placement, now: Long = System.currentTimeMillis(), prune: Boolean): () -> Unit {
        require(store.source == key)
        val refreshingCook = store.serverCookState() == ServerCookState.Refreshing
        check(store.readableDatabase.serverPending() == null || refreshingCook && prune)
        val base = store.serverBase()
        val linked = base.entries.associate { it.value.remoteId to it.key }
        fun serverId(type: String, id: String) = linked[id] ?: serverUuid(type, id)
        val remote = linkedMapOf<String, Pair<String, CloudRecord>>()
        val staged = mutableMapOf<String, String>()

        fun photo(row: JSONObject): String? {
            val path = row.stringOrEmpty("photoUrl").takeIf { it.isNotBlank() } ?: return null
            staged[path]?.let { return it }
            val bytes = api.photo(path)
            val image = PhotoCodec.decode(bytes, 1600)
            val normalized = try {
                if (bytes.size <= PhotoCodec.MAX_BYTES) bytes else PhotoCodec.encode(image)
            } finally { image.recycle() }
            // Staged blobs are invisible until the records commit together.
            // Use the editor's normal orphan cleanup after an interrupted pull.
            return store.photos.stage(normalized).also { staged[path] = it }
        }

        fun add(row: JSONObject, record: CloudRecord) {
            require(remote.put(record.id, row.id() to record) == null)
        }
        fun rows(operation: String, field: String, month: String? = null) =
            api.rows(home, operation, month).rows(field, 20_000) { it }

        for (row in rows("inventory:list", "items")) with(row) {
            val place = Place.entries.single { it.name.equals(required("locationId"), ignoreCase = true) }
            val food = Food(id = serverId("food", id()), name = required("name", 4096),
                place = place, quantity = requireNotNull(finite("quantity")).toBigDecimal().stripTrailingZeros(),
                unit = required("unit"), expires = day("expiresOn"), category = stringOrEmpty("category"),
                note = stringOrEmpty("notes"), barcode = stringOrEmpty("barcode"), photo = photo(row),
                nutritionJSON = optJSONObject("nutritionPer100g")?.toString(), foodFactsJSON = optJSONObject("foodFacts")?.toString(),
                createdAt = optLong("createdAt", now))
            require(food.quantity.signum() >= 0)
            add(row, CloudRecords.food(food))
        }
        for (row in rows("recipes:list", "recipes")) with(row) {
            val recipe = Recipe(id = serverId("recipe", id()), title = required("title", 4096),
                summary = stringOrEmpty("description"), servings = positive("servings"),
                totalTimeMinutes = positive("totalTimeMinutes"), notes = stringOrEmpty("notes"),
                sourceURL = stringOrEmpty("sourceUrl"), favorited = optBoolean("favorited"),
                lastCookedAt = day("lastCookedAt")?.millis(), photo = photo(row),
                caloriesKcal = finite("caloriesKcal"), proteinGrams = finite("proteinGrams"),
                carbsGrams = finite("carbsGrams"), fatGrams = finite("fatGrams"),
                createdAt = day("updatedAt")?.millis() ?: now,
                tags = optJSONArray("tags")?.let { tags -> List(tags.length()) { tags.getString(it) } }.orEmpty(),
                ingredients = row.serverIngredients(), steps = row.serverSteps())
            add(row, CloudRecords.recipe(recipe))
        }
        for ((index, row) in rows("shoppingList:get", "items").withIndex()) with(row) {
            val qty = finite("quantity")
            val food = Food(id = serverId("shopping", id()), name = required("name", 4096).trim(),
                quantity = (qty ?: 1.0).toBigDecimal().stripTrailingZeros(), unspecified = qty == null,
                unit = stringOrEmpty("unit").trim(), shopping = true, checked = getBoolean("checked"),
                recipeId = stringOrEmpty("recipeId").takeIf { it.isNotBlank() }?.let { serverId("recipe", it) },
                category = stringOrEmpty("category"), note = stringOrEmpty("note"),
                source = stringOrEmpty("source").ifBlank { "manual" }, createdAt = now + index)
            require(!food.out)
            add(row, CloudRecords.food(food))
        }
        for (row in rows("mealPlan:list", "entries")) with(row) {
            val date = requireNotNull(day("date"))
            val meal = PlannedMeal(serverId("recipe", required("recipeId")), date,
                MealSlot.entries.single { it.name.equals(required("slot"), true) },
                positive("servings"), stringOrEmpty("note"),
                if (getBoolean("cooked")) optLong("cookedAt", date.millis()) else null,
                id = serverId("meal", id()), createdAt = now)
            add(row, CloudRecords.meal(meal))
        }
        val month = YearMonth.now()
        for (window in listOf(month, month.minusMonths(1))) {
            for (row in rows("expiry:list", "outcomes", window.toString())) with(row) {
                val kind = required("outcome")
                require(kind in setOf("used", "wasted"))
                val date = requireNotNull(day("on"))
                add(row, CloudRecords.outcome(PantryOutcome(required("name", 4096), kind == "wasted",
                    date, day("expiresOn"), serverId("outcome", id()), date.millis())))
            }
        }
        val absent = mutableSetOf<String>()
        if (api is ServerWriter) {
            // Refresh alone never prunes the offline copy. It can still
            // invalidate a purchase decision if the owner removed the
            // revised request. A partial list is not proof of removal.
            val candidates = if (prune) {
                base.values.filter { it.row.type != CloudType.PantryOutcome && it.row.id !in remote }
            } else if (base.any { (id, old) -> old.row.type == CloudType.ShoppingItem && id !in remote }) {
                val foods = store.items().associate { it.id to CloudRecords.food(it) }
                store.readableDatabase.checkouts(base.mapValues { it.value.row }, foods)
                    .filter { it.grocery !in remote }.map { base.getValue(it.grocery) }
            } else emptyList()
            for (group in candidates.chunked(200)) {
                val missing = api.absent(home, JSONArray(group.map {
                    JSONObject().put("kind", it.row.type.name).put("id", it.remoteId)
                }))
                for (candidate in group) if (candidate.remoteId in missing) absent.add(candidate.row.id)
            }
        }
        // Revalidate membership after the final download and before publishing
        // any records. An error in any endpoint leaves the old copy intact.
        if (api.homes().none { it.id == home.id }) throw ServerIssue("This kitchen is no longer available.")
        return {
            store.writableDatabase.transaction {
                val food = store.items().associateBy { it.id }
                val local = store.serverRows()
                val reviewing = amountMarkers()
                val recipes = RecipeMerge(this)
                val spent = mutableMapOf<String, CheckoutLink>()
                val purchases = checkouts(base.mapValues { it.value.row }, local) { spent[it.grocery] = it }
                    .associateBy { it.grocery }
                markCheckoutReview(purchases.filterKeys { it in absent }.values.toList())
                if (prune) for (id in absent.sortedBy { base[it]?.row?.type == CloudType.Recipe }) {
                    val old = base.getValue(id).row
                    if (old != local[id]) continue
                    if (old.type == CloudType.Recipe && store.meals().any { it.recipeId == id }) continue
                    delete(old.type.table, "id=?", arrayOf(id))
                    delete("server_base", "id=?", arrayOf(id))
                }
                for ((id, pair) in remote) {
                    val (remoteId, row) = pair
                    val before = base[id]?.row
                    val mine = local[id]
                    require(before == null || before.type == row.type)
                    require(mine == null || mine.type == row.type && before != null)
                    val fields = row.fields.toMutableMap()
                    // The web list omits creation dates for most entities.
                    if (before != null) for (field in listOf("createdAt", "updatedAt"))
                        before.fields[field]?.let { fields[field] = it }
                    val incoming = fields.toMutableMap()
                    // A refresh can arrive between stocking and upload. Never
                    // adopt a new baseline for a pending grocery deletion
                    // without also retaining the decision in this transaction.
                    val changedRequest = before != null && row.type == CloudType.ShoppingItem &&
                        fields != before.fields
                    purchases[id]?.let { link ->
                        if (changedRequest || link.reviewing) markCheckoutReview(listOf(link), edited = true)
                    }
                    // If this lot was used up while offline, keep the newer
                    // request. There is no longer any stock to review.
                    val restore = spent[id]?.let { it.edited || changedRequest } == true
                    if (restore) delete("sync_groups", "action=?", arrayOf(spent.getValue(id).action))
                    if (before != null && mine != null) {
                        val kept = (before.fields.keys + mine.fields.keys).filterTo(mutableSetOf()) {
                            before.fields[it] != mine.fields[it]
                        }
                        // Keep the number and its unit together. A relative
                        // pantry change still needs its original base, even
                        // when another cook used exactly the same quantity.
                        val measurement = row.type == CloudType.PantryItem || row.type == CloudType.ShoppingItem
                        val changed = measurement && !mine.sameAmount(before)
                        val relative = row.type == CloudType.PantryItem && id !in reviewing &&
                            mine.fields["unit"] == before.fields["unit"] && row.fields["unit"] == before.fields["unit"]
                        val hold = changed && !relative && !mine.sameAmount(row) &&
                            (id in reviewing || !before.sameAmount(row))
                        if (hold && id !in reviewing) markAmount(id)
                        if (!hold && id in reviewing) delete("sync_groups", "action=?", arrayOf("amount:$id"))
                        if (changed) kept.addAll(listOf("quantity", "unit"))
                        // The server does not store all of the phone's metadata.
                        if (row.type == CloudType.PantryItem) {
                            val selectedPackage = before.packageChoice(mine, row)
                            if (selectedPackage === mine) kept.addAll(packageFields)
                            else if (selectedPackage === row) kept.removeAll(packageFields)
                            else {
                                kept.add("brand")
                                if (fields["foodFactsJSON"] == null) kept.add("foodFactsJSON")
                            }
                        }
                        if (row.type == CloudType.Recipe) {
                            recipes.serverLists(before, mine, row, kept, incoming)
                            kept.add("communityAuthor")
                            if (fields["lastCookedAt"] == null) kept.add("lastCookedAt")
                        }
                        for (field in kept) {
                            val value = mine.fields[field]
                            if (value == null) fields.remove(field) else fields[field] = value
                            // Keep the original base for unsent edits, especially
                            // the quantity used to calculate a relative deduction.
                            // A paused review compares the latest server
                            // pair with the phone's pair. Converged absolute
                            // changes no longer need an upload.
                            if (changed && !relative && (field == "quantity" || field == "unit")) continue
                            if (row.type == CloudType.Recipe && RecipePart.entries.any { it.field == field }) continue
                            val original = before.fields[field]
                            if (original == null) incoming.remove(field) else incoming[field] = original
                        }
                    }
                    // Preserve ordinary local deletions.
                    if ((before == null || mine != null || restore) && fields != mine?.fields) {
                        val result = row.copy(fields = fields)
                        store.photos.attach(fields["photo"] as? String)
                        when (row.type) {
                            CloudType.PantryItem, CloudType.ShoppingItem -> store.save(CloudRecords.toFood(result, food[id], rules))
                            CloudType.Recipe -> store.saveRecipe(CloudRecords.toRecipe(result))
                            CloudType.PlannedMeal -> store.saveMeal(CloudRecords.toMeal(result))
                            CloudType.PantryOutcome -> store.recordOutcome(CloudRecords.toOutcome(result))
                        }
                    }
                    replaceOrThrow("server_base", null, ContentValues().apply {
                        put("id", id)
                        put("remoteId", remoteId)
                        put("fields", row.copy(fields = incoming).cached().toString())
                        put("received", now)
                    })
                }
                recipes.persist(serverRows = remote.keys)
                store.refreshCooking(local)
                if (refreshingCook) execSQL("UPDATE server_writes SET pending=NULL")
                execSQL("INSERT OR REPLACE INTO server_refresh VALUES (1, ?, ?, ?, ?)",
                    arrayOf<Any>(now, home.id, home.name, home.role))
            }
        }
    }
}
