package com.georgevina.souschef

import org.json.JSONArray
import org.json.JSONObject

internal data class ServerBase(val remoteId: String, val row: CloudRecord)

internal fun KitchenStore.serverBase() =
    readableDatabase.rawQuery("SELECT remoteId, fields FROM server_base", null).use { c ->
        buildMap {
            while (c.moveToNext()) {
                val row = CloudRecords.fromCache(JSONObject(c.getString(1)))
                put(row.id, ServerBase(c.getString(0), row))
            }
        }
    }

internal fun KitchenStore.serverRows() = buildMap {
    items().forEach { put(it.id, CloudRecords.food(it)) }
    recipes().forEach { put(it.id, CloudRecords.recipe(it)) }
    meals().forEach { put(it.id, CloudRecords.meal(it)) }
    outcomes().forEach { put(it.id, CloudRecords.outcome(it)) }
}

// Project both the base and the current record into the server's argument
// shape. This excludes local IDs, timestamps, and device-only metadata.
internal fun CloudRecord.arguments(): JSONObject = JSONObject().apply {
    fun copy(vararg names: String) {
        for (name in names) put(name, fields[name])
    }
    when (type) {
        CloudType.PantryItem -> {
            copy("name", "unit", "quantity", "category", "notes", "barcode")
            put("locationId", fields["locationRaw"])
            val food = CloudRecords.toFood(this@arguments)
            put("expiresOn", food.expires?.toString())
            put("nutritionPer100g", food.nutritionJSON.labelObject()?.nutrients()?.asObject())
        }
        CloudType.ShoppingItem -> copy("name", "quantity", "unit", "category", "note")
        CloudType.Recipe -> {
            copy("title", "notes", "servings", "totalTimeMinutes", "caloriesKcal", "proteinGrams", "carbsGrams", "fatGrams")
            put("description", fields["summary"])
            put("sourceUrl", fields["sourceURL"])
            val recipe = CloudRecords.toRecipe(this@arguments)
            put("tags", JSONArray(recipe.tags))
            put("ingredients", JSONArray(recipe.ingredients.map { item ->
                JSONObject().put("name", item.name).put("quantity", item.quantity)
                    .put("unit", item.unit.ifBlank { null }).put("note", item.note.ifBlank { null }).apply {
                        if (item.mappingLabel.isNotBlank()) put("mapping", JSONObject().put("inventoryItemLabel", item.mappingLabel))
                    }
            }))
            put("steps", JSONArray(recipe.steps.map { JSONObject().put("text", it.text) }))
        }
        CloudType.PlannedMeal -> {
            copy("note", "servings")
            put("date", fields["day"])
            put("slot", fields["slotRaw"])
        }
        CloudType.PantryOutcome -> {
            copy("name", "on", "expiresOn")
            put("clientId", id)
            put("outcome", string("outcomeRaw"))
        }
    }
}

internal data class ServerChange(val op: JSONObject, val sent: CloudRecord?, val photo: String? = null)

internal fun serverChanges(base: Map<String, ServerBase>, local: Map<String, CloudRecord>): List<ServerChange> = buildList {
    fun operation(row: CloudRecord, fields: JSONObject) = JSONObject().put("localId", row.id)
        .put("kind", row.type.name).put("remoteId", base[row.id]?.remoteId).put("fields", fields)

    // Remove dependent records before their recipe. Insert in reverse dependency order.
    for ((id, old) in base.entries.sortedBy { it.value.row.type == CloudType.Recipe }) {
        if (id !in local && old.row.type != CloudType.PantryOutcome)
            add(ServerChange(operation(old.row, JSONObject()).put("deleted", true), null))
    }
    for ((id, row) in local.entries.sortedBy { it.value.type != CloudType.Recipe }) {
        val old = base[id]?.row
        require(old == null || old.type == row.type)
        if (old != null && (old.fields == row.fields || row.type == CloudType.PantryOutcome)) continue
        val args = row.arguments()
        val before = old?.arguments() ?: JSONObject()
        val changes = JSONObject()
        for (key in args.keys().asSequence().toSet() + before.keys().asSequence().toSet()) {
            if (!args.has(key)) changes.put(key, JSONObject.NULL)
            else if (!before.has(key) || args.get(key).toString() != before.get(key).toString())
                changes.put(key, args.get(key))
        }
        val op = operation(row, changes)
        fun flag(key: String, value: Boolean, previous: Boolean) {
            if (value != previous) op.put(key, value)
        }
        when (row.type) {
            CloudType.PantryItem -> if (old != null) {
                if (changes.has("unit")) changes.put("quantity", args.getDouble("quantity"))
                else if (changes.has("quantity")) {
                    changes.remove("quantity")
                    // The server clears the expiry itself if the final stock
                    // reaches zero. Keep a concurrent refill's new expiry.
                    if (args.getDouble("quantity") == 0.0 && changes.isNull("expiresOn"))
                        changes.remove("expiresOn")
                    changes.put("quantityDelta", args.getDouble("quantity") - before.getDouble("quantity"))
                    op.put("expectedUnit", before.getString("unit"))
                }
            }
            CloudType.ShoppingItem -> {
                // Send a complete measurement even to v1 servers without
                // atomic preconditions. Missing values are intentional clears.
                if (old != null && !old.sameAmount(row)) {
                    changes.put("quantity", args.opt("quantity") ?: JSONObject.NULL)
                    changes.put("unit", args.opt("unit") ?: JSONObject.NULL)
                }
                val checked = row.number("checked") == 1L
                flag("checked", checked, old?.number("checked") == 1L)
                if (old == null) changes.put("source", row.string("sourceRaw")).put("mergeDuplicate", !checked)
            }
            CloudType.Recipe -> flag("favorite", row.number("favorited") == 1L, old?.number("favorited") == 1L)
            CloudType.PlannedMeal -> flag("cooked", "cookedAt" in row.fields, old?.fields?.containsKey("cookedAt") == true)
            CloudType.PantryOutcome -> Unit
        }
        if (old == null && row.type in setOf(CloudType.PlannedMeal, CloudType.ShoppingItem)) {
            val link = row.string("recipeUUID")
            if (local[link]?.type == CloudType.Recipe) {
                val remote = base[link]?.remoteId
                if (remote == null) op.put("recipeLocalId", link) else changes.put("recipeId", remote)
            } else if (row.type == CloudType.PlannedMeal) throw ServerIssue("Choose a recipe for the planned meal before syncing.")
        }
        val photoChanged = row.fields["photo"] != old?.fields?.get("photo")
        val photo = row.fields["photo"] as? String
        if (photoChanged && photo == null) changes.put("photoUrl", JSONObject.NULL)
        if (changes.length() > 0 || photoChanged || op.has("checked") || op.has("favorite") || op.has("cooked"))
            add(ServerChange(op, row, photo.takeIf { photoChanged }))
    }
}
