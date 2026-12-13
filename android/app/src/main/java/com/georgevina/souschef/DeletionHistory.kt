package com.georgevina.souschef

import androidx.core.database.sqlite.transaction

data class DeleteNotice(val name: String, val token: String = newId())

internal data class DeletedRows(
    val notice: DeleteNotice,
    val items: List<Food> = emptyList(),
    val recipe: Recipe? = null,
    val meals: List<PlannedMeal> = emptyList(),
    val publication: CommunityCopy? = null,
    val missingRecipe: Boolean = false,
)

// Scoped to the open kitchen. Only Kitchen's serialized writer touches the
// stack. A rotation retains the view model, a process restart forgets it.
internal class DeletionHistory(private val source: KitchenSource?) {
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
        require(db.source == source)
        val deleted = db.writableDatabase.transaction { db.operation() }
        stack.addLast(deleted)
    }

    fun undo(db: KitchenStore, notice: DeleteNotice) {
        require(db.source == source)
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
            if (items().find { it.id == single.id } != single) throw FoodChanged()
            remove(single)
        } else changeGroceries(rows, restore = false)
        DeletedRows(DeleteNotice(title), items = rows.toList())
    }
}

internal fun KitchenStore.deleteMeal(meal: PlannedMeal) = deletions.delete(this) {
    if (meals().find { it.id == meal.id } != meal) throw MealChanged()
    writableDatabase.delete("meals", "id = ?", arrayOf(meal.id))
    // Keep the session linked, just as for a remote deletion. Without
    // its meal ID a resumed cook could spend stock as an unplanned meal.
    // Undo can restore the same ID while the original timer keeps running.
    DeletedRows(DeleteNotice("the planned meal"), meals = listOf(meal),
        missingRecipe = recipes().none { it.id == meal.recipeId })
}

internal fun KitchenStore.deleteRecipe(recipe: Recipe) = deletions.delete(this) {
    if (storedRecipe(recipe.id) != recipe) throw StalePlan()
    val linked = meals().filter { it.recipeId == recipe.id }
    val publication = communityCopies().values.firstOrNull { it.recipe == recipe.id }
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
            execSQL("INSERT OR IGNORE INTO community_links(origin,remote,revision,recipe,dismissed,author) VALUES(?,?,?,?,?,?)",
                arrayOf<Any>(it.origin, it.remote, it.revision, recipe.id, it.dismissed, it.author))
        }
    }
    for (meal in entry.meals) {
        // Existing unresolved plans can be restored as they were. Avoid
        // creating a new dangling reference after a remote recipe deletion.
        if (meal.id !in occupied && (entry.missingRecipe || meal.recipeId in recipeIds)) saveMeal(meal)
    }
}
