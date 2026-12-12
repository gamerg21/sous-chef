package com.georgevina.souschef

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal enum class CloudType(val table: String) {
    PantryItem("food"), ShoppingItem("food"), Recipe("recipes"), PlannedMeal("meals"), PantryOutcome("outcomes")
}

internal data class CloudRecord(
    val id: String,
    val type: CloudType,
    val fields: Map<String, Any>,
    val tag: String? = null,
) {
    init { require(UUID.fromString(id).toString().equals(id, true)) }

    fun string(key: String) = fields[key] as? String ?: ""
    fun number(key: String) = fields[key] as? Number
    fun wire(keys: Set<String> = fields.keys): JSONObject {
        val result = JSONObject().put("recordName", id).put("recordType", type.name).put("recordChangeTag", tag)
        val values = JSONObject()
        for (key in keys) {
            val value = fields[key]
            val kind = CloudRecords.fieldType(key, type)
            val encoded = when (value) {
                null -> JSONObject.NULL
                is List<*> -> JSONArray(value)
                else -> value
            }
            values.put(key, JSONObject().put("type", kind).put("value", encoded))
        }
        return result.put("fields", values)
    }
}

// Only fields represented by Android are sent, and updates patch changed keys.
// Keep JSON byte order intact so unrelated edits never rewrite a label.
internal object CloudRecords {
    private val types = mapOf(
        "STRING" to "name brand locationRaw unit category notes barcode title summary sourceURL communityAuthor note sourceRaw recipeUUID day slotRaw outcomeRaw on",
        "TIMESTAMP" to "createdAt updatedAt lastCookedAt cookedAt expiresOn",
        "DOUBLE" to "quantity caloriesKcal proteinGrams carbsGrams fatGrams",
        "INT64" to "checked favorited servings totalTimeMinutes",
        "BYTES" to "ingredientsJSON stepsJSON nutritionJSON foodFactsJSON",
        "STRING_LIST" to "tags",
        "ASSET" to "photo",
    ).flatMap { (kind, keys) -> keys.split(' ').map { it to kind } }.toMap()

    fun fieldType(key: String, type: CloudType? = null) =
        if (key == "expiresOn" && type == CloudType.PantryOutcome) "STRING" else types.getValue(key)

    private fun jsonBytes(array: JSONArray) = Base64.getEncoder().encodeToString(array.toString().toByteArray())
    private fun array(value: String) = if (value.isEmpty()) JSONArray()
        else JSONArray(String(Base64.getDecoder().decode(value), Charsets.UTF_8))

    fun fromWire(record: JSONObject): CloudRecord {
        val type = CloudType.valueOf(record.getString("recordType"))
        val wire = record.getJSONObject("fields")
        val fields = buildMap<String, Any> {
            for (key in wire.keys()) {
                if (key !in types) continue
                val field = wire.getJSONObject(key)
                if (field.isNull("value")) continue
                put(key, when (fieldType(key, type)) {
                    "ASSET" -> {
                        // The bridge replaces signed URLs with content digests.
                        require(type == CloudType.Recipe || type == CloudType.PantryItem)
                        val digest = field.get("value")
                        require(digest is String && digest.matches(Regex("[a-f0-9]{64}")))
                        digest
                    }
                    "DOUBLE" -> field.getDouble("value").also { require(it.isFinite()) }
                    "TIMESTAMP", "INT64" -> field.getLong("value")
                    "STRING_LIST" -> field.getJSONArray("value").let { a -> List(a.length()) { a.getString(it) } }
                    else -> field.getString("value")
                })
            }
        }
        return CloudRecord(record.getString("recordName"), type, fields, record.optString("recordChangeTag").ifBlank { null })
    }

    private fun MutableMap<String, Any>.text(key: String, value: String?) {
        if (!value.isNullOrBlank()) put(key, value)
    }

    fun food(row: Food) = CloudRecord(row.id, if (row.shopping) CloudType.ShoppingItem else CloudType.PantryItem, buildMap {
        put("name", row.name)
        put("createdAt", row.createdAt)
        if (!row.unspecified) put("quantity", row.quantity.toDouble())
        text("unit", row.unit)
        text("category", row.category)
        if (row.shopping) {
            put("checked", if (row.checked) 1L else 0L)
            put("sourceRaw", row.source)
            text("recipeUUID", row.recipeId)
            text("note", row.note)
        } else {
            put("locationRaw", row.place.name.lowercase())
            text("notes", row.note)
            text("barcode", row.barcode)
            text("brand", row.brand)
            row.nutritionJSON?.let { put("nutritionJSON", Base64.getEncoder().encodeToString(it.toByteArray())) }
            row.foodFactsJSON?.let { put("foodFactsJSON", Base64.getEncoder().encodeToString(it.toByteArray())) }
            text("photo", row.photo)
            row.expires?.let { put("expiresOn", it.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()) }
        }
    })

    fun recipe(row: Recipe) = CloudRecord(row.id, CloudType.Recipe, buildMap {
        put("title", row.title)
        text("photo", row.photo)
        put("createdAt", row.createdAt)
        put("updatedAt", row.updatedAt)
        put("favorited", if (row.favorited) 1L else 0L)
        text("summary", row.summary)
        text("notes", row.notes)
        text("sourceURL", row.sourceURL)
        text("communityAuthor", row.communityAuthor)
        if (row.tags.isNotEmpty()) put("tags", row.tags)
        row.servings?.let { put("servings", it.toLong()) }
        row.totalTimeMinutes?.let { put("totalTimeMinutes", it.toLong()) }
        row.lastCookedAt?.let { put("lastCookedAt", it) }
        row.caloriesKcal?.let { put("caloriesKcal", it) }
        row.proteinGrams?.let { put("proteinGrams", it) }
        row.carbsGrams?.let { put("carbsGrams", it) }
        row.fatGrams?.let { put("fatGrams", it) }
        if (row.ingredients.isNotEmpty()) put("ingredientsJSON", jsonBytes(RecipeCodec.ingredients(row.ingredients)))
        if (row.steps.isNotEmpty()) put("stepsJSON", jsonBytes(RecipeCodec.steps(row.steps)))
    })

    fun meal(row: PlannedMeal) = CloudRecord(row.id, CloudType.PlannedMeal, buildMap {
        put("day", row.day.toString())
        put("slotRaw", row.slot.name.lowercase())
        text("recipeUUID", row.recipeId)
        row.servings?.let { put("servings", it.toLong()) }
        text("note", row.note)
        row.cookedAt?.let { put("cookedAt", it) }
        put("createdAt", row.createdAt)
        put("updatedAt", row.updatedAt)
    })

    fun outcome(row: PantryOutcome) = CloudRecord(row.id, CloudType.PantryOutcome, buildMap {
        put("name", row.name)
        put("outcomeRaw", if (row.wasted) "wasted" else "used")
        put("on", row.on.toString())
        text("expiresOn", row.expires?.toString())
        put("createdAt", row.createdAt)
    })

    private fun CloudRecord.flag(key: String) = number(key)?.toLong() == 1L

    fun toFood(record: CloudRecord, previous: Food? = null, placement: Placement? = null) = with(record) {
        val shopping = type == CloudType.ShoppingItem
        val name = string("name")
        require(name.isNotBlank())
        val location = if (shopping) previous?.place ?: placement?.suggest(name, string("category")) ?: Place.Pantry
            else Place.entries.firstOrNull { it.name.equals(string("locationRaw"), true) } ?: Place.Pantry
        val amount = number("quantity")?.toDouble()
        fun label(key: String) = string(key).takeUnless { shopping || it.isBlank() }?.let {
            val bytes = Base64.getDecoder().decode(it)
            bytes.toString(Charsets.UTF_8).also { text -> require(text.toByteArray().contentEquals(bytes)) }
        }
        Food(id, name.trim(), (amount ?: 1.0).toBigDecimal().stripTrailingZeros(),
            string("unit").trim().ifEmpty { if (shopping) "" else "each" }, location,
            if (shopping) previous?.expires else number("expiresOn")?.let {
                Instant.ofEpochMilli(it.toLong()).atZone(ZoneId.systemDefault()).toLocalDate()
            }, shopping, shopping && flag("checked"), string("recipeUUID").ifEmpty { null },
            shopping && amount == null, string(if (shopping) "note" else "notes"),
            number("createdAt")?.toLong() ?: 0L, string("brand"), string("category"),
            string("barcode"), string("sourceRaw").ifBlank { "manual" }, string("photo").ifEmpty { null },
            label("nutritionJSON"), label("foodFactsJSON"))
    }

    fun toRecipe(record: CloudRecord): Recipe = with(record) {
        val data = JSONObject(fields).put("id", id)
            .put("title", string("title").trim())
            .put("ingredients", array(string("ingredientsJSON")))
            .put("steps", array(string("stepsJSON")))
            .put("tags", JSONArray(fields["tags"] as? List<*> ?: emptyList<String>()))
            .put("favorited", flag("favorited"))
            .put("createdAt", number("createdAt") ?: 0L)
            .put("updatedAt", number("updatedAt") ?: 0L)
        RecipeCodec.decode(data.toString())
    }

    fun toMeal(record: CloudRecord) = with(record) {
        PlannedMeal(string("recipeUUID"), LocalDate.parse(string("day")),
            MealSlot.entries.firstOrNull { it.name.equals(string("slotRaw"), true) } ?: MealSlot.Dinner,
            number("servings")?.toInt(), string("note"), number("cookedAt")?.toLong(), id,
            number("createdAt")?.toLong() ?: 0L, number("updatedAt")?.toLong() ?: 0L)
    }

    fun toOutcome(record: CloudRecord) = with(record) {
        require(string("outcomeRaw") in setOf("used", "wasted"))
        PantryOutcome(string("name"), string("outcomeRaw") == "wasted", LocalDate.parse(string("on")),
            string("expiresOn").ifBlank { null }?.let(LocalDate::parse), id, number("createdAt")?.toLong() ?: 0L)
    }

    // Project the server through the local model before comparing. Swift's
    // JSON key order and the time of day of an expiry are not Android edits.
    fun canonical(record: CloudRecord): CloudRecord = when (record.type) {
        CloudType.PantryItem, CloudType.ShoppingItem -> food(toFood(record))
        CloudType.Recipe -> recipe(toRecipe(record))
        CloudType.PlannedMeal -> meal(toMeal(record))
        CloudType.PantryOutcome -> outcome(toOutcome(record))
    }.copy(tag = record.tag)
}
