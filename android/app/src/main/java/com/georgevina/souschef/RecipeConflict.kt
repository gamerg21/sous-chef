package com.georgevina.souschef

import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import org.json.JSONObject

internal const val RECIPE_NOTICE = "Review recipe changes in Sync and Storage before syncing again."
internal class RecipeConflict : CloudFailure("RECIPE_CONFLICT")
internal enum class RecipePart(val field: String, val argument: String) {
    Ingredients("ingredientsJSON", "ingredients"), Steps("stepsJSON", "steps")
}
internal enum class RecipeChoice { Device, Household, Both }

// CloudKit stores each list as one blob. Merge by stable row ID, never by
// position or similar wording. Treat an ingredient's amount, unit, name and
// pantry link as one value. A deletion against an edit also needs review.
internal fun <T : Any> mergeRecipeLines(
    base: List<T>, device: List<T>, household: List<T>, id: (T) -> String,
): List<T>? {
    val old = base.associateBy(id)
    val mine = device.associateBy(id)
    val theirs = household.associateBy(id)
    if (old.size != base.size || mine.size != device.size || theirs.size != household.size) return null
    val merged = mutableMapOf<String, T>()
    for (key in old.keys + mine.keys + theirs.keys) {
        if (key.isBlank()) return null
        val left = mine[key]
        val right = theirs[key]
        val value = when {
            left == right || right == old[key] -> left
            left == old[key] -> right
            else -> return null
        }
        if (value != null) merged[key] = value
    }
    // Discard agreed deletions before comparing order. One cook can move
    // rows while another edits the text. Never guess between two orders.
    val original = old.keys.filter { it in merged }
    val a = mine.keys.filter { it in merged }
    val b = theirs.keys.filter { it in merged }
    val order = when {
        a == b || b == original -> a
        a == original -> b
        else -> return null
    }
    return order.map(merged::getValue)
}

internal data class RecipeMarker(val id: String, val part: RecipePart) {
    val action get() = "recipe:${part.name}:$id"
}

private fun SQLiteDatabase.recipeMarkers() =
    rawQuery("SELECT action,record FROM sync_groups WHERE action LIKE 'recipe:%' ORDER BY seq", null).use { rows ->
        buildSet {
            while (rows.moveToNext()) add(RecipeMarker(rows.getString(1),
                RecipePart.valueOf(rows.getString(0).split(':')[1])))
        }
    }

// Journal only the affected sections. The two versions are already in
// recipes and cloud_base, and neither schema nor CloudKit needs a new field.
internal class RecipeMerge(private val db: SQLiteDatabase) {
    private val reviewing = db.recipeMarkers()
    private val held = mutableSetOf<RecipeMarker>()

    fun combine(
        base: CloudRecord, local: CloudRecord, remote: CloudRecord, merged: CloudRecord,
        interrupted: CloudRecord? = null,
    ): CloudRecord {
        // A later edit may even have undone the submitted change. The
        // pre-upload list is no longer a trustworthy common ancestor.
        fun uncertain(part: RecipePart) = interrupted != null &&
            interrupted.fields[part.field] != base.fields[part.field]
        val parts = RecipePart.entries.filter { part ->
            val field = part.field
            local.fields[field] != remote.fields[field] &&
                (uncertain(part) || RecipeMarker(local.id, part) in reviewing ||
                    local.fields[field] != base.fields[field] && remote.fields[field] != base.fields[field])
        }
        if (parts.isEmpty()) return merged
        val old = CloudRecords.toRecipe(base)
        val mine = CloudRecords.toRecipe(local)
        val theirs = CloudRecords.toRecipe(remote)
        val fields = merged.fields.toMutableMap()
        for (part in parts) {
            val marker = RecipeMarker(local.id, part)
            val combined = if (uncertain(part) || marker in reviewing) null else when (part) {
                RecipePart.Ingredients -> mergeRecipeLines(old.ingredients, mine.ingredients, theirs.ingredients, Ingredient::id)
                    ?.let { CloudRecords.recipe(mine.copy(ingredients = it)) }
                RecipePart.Steps -> mergeRecipeLines(old.steps, mine.steps, theirs.steps, RecipeStep::id)
                    ?.let { CloudRecords.recipe(mine.copy(steps = it)) }
            }
            if (combined == null) held.add(marker)
            val value = (combined ?: local).fields[part.field]
            if (value == null) fields.remove(part.field) else fields[part.field] = value
        }
        return merged.copy(fields = fields)
    }

    // A companion recipe update replaces all row IDs in each edited
    // section. Compare the ordered server fields, never the transient IDs.
    // Always rebase these sections on the latest download. Keeping a
    // different local list then requires a guarded upload.
    fun serverLists(
        base: CloudRecord, mine: CloudRecord, remote: CloudRecord, kept: MutableSet<String>,
        baseline: MutableMap<String, Any>,
    ) {
        val lists = RecipePart.entries.filter { part ->
            val field = part.field
            mine.fields[field] != remote.fields[field] || mine.fields[field] != base.fields[field]
        }
        if (lists.isEmpty()) return
        val old = base.arguments()
        val local = mine.arguments()
        val household = remote.arguments()
        for (part in lists) {
            val key = part.argument
            val marker = RecipeMarker(mine.id, part)
            val current = local.getJSONArray(key).toString()
            val incoming = household.getJSONArray(key).toString()
            val original = old.getJSONArray(key).toString()
            // A saved list can come back with new row IDs. Keep the
            // device's IDs for timers and for later deletion checks.
            if (current == incoming) {
                val value = mine.fields[part.field]
                if (value == null) baseline.remove(part.field) else baseline[part.field] = value
            }
            if (current == incoming || current != original) kept.add(part.field)
            else kept.remove(part.field)
            if (current != incoming && current != original && (marker in reviewing || incoming != original))
                held.add(marker)
        }
    }

    fun receipt(id: String, base: CloudRecord? = null, sent: CloudRecord? = null): JSONObject? {
        val parts = RecipePart.entries.filter {
            val marker = RecipeMarker(id, it)
            marker in held && (sent != null || marker in reviewing)
        }
        if (parts.isEmpty()) return null
        val previous = if (sent == null) db.recipeReceipt(id) else null
        return JSONObject().apply {
            for (part in parts) {
                val field = part.field
                if (sent != null && sent.fields[field] != base?.fields?.get(field))
                    put(field, sent.fields[field] ?: JSONObject.NULL)
                else if (previous?.has(field) == true) put(field, previous.get(field))
            }
        }.takeIf { it.length() > 0 }
    }

    fun persist(serverRows: Set<String>? = null): Boolean {
        check(db.inTransaction())
        // A partial companion response cannot settle a missing recipe.
        if (serverRows != null) held.addAll(reviewing.filter { it.id !in serverRows })
        for (marker in reviewing - held) {
            db.delete("sync_groups", "action=?", arrayOf(marker.action))
            // Editing back to the household version can settle a section
            // without a dialog or a new server tag.
            if (serverRows == null) db.clearRecipeReceipt(marker.id, marker.part)
        }
        for (marker in held - reviewing) db.execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)",
            arrayOf(marker.action, marker.id))
        return held.isNotEmpty()
    }
}

private fun SQLiteDatabase.recipeCache(id: String): JSONObject? =
    rawQuery("SELECT fields FROM cloud_base WHERE id=?", arrayOf(id)).use { rows ->
        if (rows.moveToFirst()) JSONObject(rows.getString(0)) else null
    }

private fun SQLiteDatabase.recipeReceipt(id: String) = recipeCache(id)?.optJSONObject("attemptedRecipe")

private fun SQLiteDatabase.clearRecipeReceipt(id: String, part: RecipePart? = null) {
    val cached = recipeCache(id) ?: return
    val receipt = cached.optJSONObject("attemptedRecipe") ?: return
    if (part != null && receipt.remove(part.field) == null) return
    if (part == null || receipt.length() == 0) cached.remove("attemptedRecipe")
    execSQL("UPDATE cloud_base SET fields=? WHERE id=?", arrayOf(cached.toString(), id))
}

internal data class RecipeReview(
    val scope: String, val mine: Recipe, val household: CloudRecord, val parts: Set<RecipePart>,
    val submitted: Set<RecipePart> = emptySet(), val attempted: Recipe? = null,
) {
    val theirs get() = CloudRecords.toRecipe(household)
}

internal fun KitchenStore.recipeReviews(): List<RecipeReview> {
    val server = source is ServerKey
    if (household == null && !server) return emptyList()
    val markers = readableDatabase.recipeMarkers()
    if (markers.isEmpty()) return emptyList()
    val baseline = if (server) serverBase().mapValues { it.value.row } else readableDatabase.cloudBaseline()
    return markers.groupBy { it.id }.mapNotNull { (id, rows) ->
        val recipe = storedRecipe(id) ?: return@mapNotNull null
        val local = CloudRecords.recipe(recipe)
        val other = baseline[id] ?: return@mapNotNull null
        val parts = rows.map { it.part }.filterTo(mutableSetOf()) {
            if (server) local.arguments().getJSONArray(it.argument).toString() != other.arguments().getJSONArray(it.argument).toString()
            else local.fields[it.field] != other.fields[it.field]
        }
        if (parts.isEmpty()) return@mapNotNull null
        if (server) return@mapNotNull RecipeReview(scopeId, recipe, other, parts)
        val receipt = readableDatabase.recipeReceipt(id)
        val submitted = parts.filterTo(mutableSetOf()) { receipt?.has(it.field) == true }
        val attempted = if (submitted.isEmpty()) null else {
            val fields = other.fields.toMutableMap()
            for (part in submitted) {
                val value = receipt?.opt(part.field) as? String
                if (value == null) fields.remove(part.field) else fields[part.field] = value
            }
            CloudRecords.toRecipe(other.copy(fields = fields))
        }
        RecipeReview(scopeId, recipe, other, parts, submitted, attempted)
    }
}

internal fun KitchenStore.resolveRecipe(review: RecipeReview, choice: RecipeChoice) {
    writableDatabase.transaction {
        if (scopeId != review.scope || isDetached() || serverPending() != null ||
            rawQuery("SELECT 1 FROM cloud_attempt LIMIT 1", null).use { it.moveToFirst() } ||
            review !in recipeReviews()) throw StalePlan()
        val mine = review.mine
        if (choice != RecipeChoice.Device) {
            val theirs = review.theirs
            // Apply only the reviewed sections. Preserve notes, favorites,
            // meal history and all unrelated edits on the original recipe.
            // The transaction already checked the exact recipe snapshot.
            // Use the household refresh path so a companion replacement
            // can match a unique, unchanged step even after ID rotation.
            saveRecipe(mine.copy(
                ingredients = if (RecipePart.Ingredients in review.parts) theirs.ingredients else mine.ingredients,
                steps = if (RecipePart.Steps in review.parts) theirs.steps else mine.steps))
            refreshCooking(mapOf(mine.id to CloudRecords.recipe(mine)))
            if (choice == RecipeChoice.Both) {
                val copy = mine.independentCopy("${mine.title} (copy)")
                saveRecipeEdit(null, copy)
                linkEdits(listOf(mine.id, copy.id))
            }
        }
        if (household != null) clearRecipeReceipt(mine.id)
        delete("sync_groups", "action LIKE 'recipe:%' AND record=?", arrayOf(mine.id))
    }
}
