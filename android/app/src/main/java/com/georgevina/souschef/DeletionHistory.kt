package com.georgevina.souschef

import android.database.SQLException
import androidx.core.database.sqlite.transaction

data class DeleteNotice(val name: String, val token: String = newId())

internal data class SavedPublication(val origin: String, val remote: String, val revision: Long)

internal data class DeletedRows(
    val notice: DeleteNotice,
    val items: List<Food> = emptyList(),
    val recipe: Recipe? = null,
    val meals: List<PlannedMeal> = emptyList(),
    val publication: SavedPublication? = null,
    val missingRecipe: Boolean = false,
)

// Scoped to the open kitchen. Only Kitchen's serialized writer touches the
// stack. A rotation retains the view model, a process restart forgets it.
internal class DeletionHistory(private val household: HouseholdKey?) {
    private val stack = ArrayDeque<DeletedRows>()
    val latest get() = stack.lastOrNull()?.notice

    // Retain only photo keys in memory. The actual bytes stay in SQLite.
    fun photos(): Set<String> = buildSet {
        for (entry in stack) {
            entry.recipe?.photo?.let(::add)
            entry.items.mapNotNullTo(this) { it.photo }
        }
    }

    fun delete(db: KitchenStore, operation: KitchenStore.() -> DeletedRows) {
        require(db.household == household)
        val deleted = db.writableDatabase.transaction { db.operation() }
        stack.addLast(deleted)
    }

    fun undo(db: KitchenStore, notice: DeleteNotice) {
        require(db.household == household)
        val entry = stack.lastOrNull()?.takeIf { it.notice == notice } ?: return
        db.restoreDeletion(entry)
        // Leave this action available on rollback.
        stack.removeLast()
    }
}

internal fun KitchenStore.deleteFood(rows: List<Food>, name: String? = null) {
    if (rows.isEmpty()) return
    val single = rows.singleOrNull()
    val title = single?.name ?: name ?: "${rows.size} items"
    deletions.delete(this) {
        if (single != null && !single.shopping) {
            if (items().find { it.id == single.id } != single) throw SQLException("Pantry item changed")
            remove(single)
        } else changeGroceries(rows, restore = false)
        DeletedRows(DeleteNotice(title), items = rows.toList())
    }
}

internal fun KitchenStore.deleteMeal(meal: PlannedMeal) = deletions.delete(this) {
    if (meals().find { it.id == meal.id } != meal) throw SQLException("Meal changed")
    writableDatabase.delete("meals", "id = ?", arrayOf(meal.id))
    writableDatabase.execSQL("UPDATE cook SET mealId = NULL WHERE mealId = ?", arrayOf(meal.id))
    DeletedRows(DeleteNotice("the planned meal"), meals = listOf(meal),
        missingRecipe = recipes().none { it.id == meal.recipeId })
}

internal fun KitchenStore.deleteRecipe(recipe: Recipe) = deletions.delete(this) {
    if (recipes().find { it.id == recipe.id } != recipe) throw SQLException("Recipe changed")
    val linked = meals().filter { it.recipeId == recipe.id }
    val publication = readableDatabase.rawQuery(
        "SELECT origin,remote,revision FROM community_links WHERE recipe=?", arrayOf(recipe.id)
    ).use { if (it.moveToFirst()) SavedPublication(it.getString(0), it.getString(1), it.getLong(2)) else null }
    removeRecipe(recipe.id)
    DeletedRows(DeleteNotice(recipe.title), recipe = recipe, meals = linked, publication = publication)
}

private fun KitchenStore.restoreDeletion(entry: DeletedRows) = writableDatabase.transaction {
    // Sync can return a newer row while an undo offer is open. Preserve it,
    // restore only missing IDs and never move an ID between record types.
    val recipeIds = recipes().mapTo(mutableSetOf()) { it.id }
    val occupied = buildSet {
        addAll(recipeIds)
        items().mapTo(this) { it.id }
        meals().mapTo(this) { it.id }
        outcomes().mapTo(this) { it.id }
    }
    val missing = entry.items.filterNot { it.id in occupied }
    if (missing.isNotEmpty()) {
        if (missing.first().shopping) changeGroceries(missing, restore = true)
        else {
            val pantry = missing.single()
            photos.attach(pantry.photo)
            save(pantry)
        }
    }
    val recipe = entry.recipe
    if (recipe != null && recipe.id !in occupied) {
        photos.attach(recipe.photo)
        saveRecipe(recipe)
        recipeIds.add(recipe.id)
        // The user may have saved a new copy since deleting this one.
        entry.publication?.let {
            execSQL("INSERT OR IGNORE INTO community_links(origin,remote,revision,recipe) VALUES(?,?,?,?)",
                arrayOf<Any>(it.origin, it.remote, it.revision, recipe.id))
        }
    }
    for (meal in entry.meals) {
        // Existing unresolved plans can be restored as they were. Avoid
        // creating a new dangling reference after a remote recipe deletion.
        if (meal.id !in occupied && (entry.missingRecipe || meal.recipeId in recipeIds)) saveMeal(meal)
    }
}
