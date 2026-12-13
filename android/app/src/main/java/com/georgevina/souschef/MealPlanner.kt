package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import java.math.BigDecimal
import java.math.MathContext
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.WeekFields
import java.util.Locale

enum class MealSlot { Breakfast, Lunch, Dinner, Snack }

data class PlannedMeal(
    val recipeId: String,
    val day: LocalDate,
    val slot: MealSlot = MealSlot.Dinner,
    val servings: Int? = null,
    val note: String = "",
    val cookedAt: Long? = null,
    val id: String = newId(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
) {
    fun scale(recipe: Recipe): Double =
        if (servings != null && servings > 0 && recipe.servings != null && recipe.servings > 0) servings.toDouble() / recipe.servings else 1.0
}

internal data class WeekNeeds(val missing: List<Ingredient>, val checks: List<String>, val count: Int)
internal data class WeekShopResult(val added: Int, val updated: Int) {
    val message: String get() {
        fun items(count: Int) = if (count == 1) "1 item" else "$count items"
        return when {
            added == 0 && updated == 0 -> "Your list already covers this week"
            updated == 0 -> "Added ${items(added)} to your list"
            added == 0 -> "Topped up ${items(updated)} on your list"
            else -> "Added $added and topped up $updated on your list"
        }
    }
}

internal data class ListGap(val needs: Int, val covered: Int, val changes: List<Food>, val result: WeekShopResult) {
    val remaining get() = needs - covered
}

internal object MealPlanner {
    fun start(day: LocalDate) = day.with(WeekFields.of(Locale.getDefault()).dayOfWeek(), 1)
    fun tonight(meals: List<PlannedMeal>, now: LocalDateTime): PlannedMeal? {
        val open = meals.filter { it.day == now.toLocalDate() && it.cookedAt == null }
            .sortedWith(compareBy<PlannedMeal> { it.slot }.thenBy { it.createdAt })
        val current = when {
            now.hour < 11 -> MealSlot.Breakfast
            now.hour < 16 -> MealSlot.Lunch
            else -> MealSlot.Dinner
        }
        return open.find { it.slot == MealSlot.Dinner } ?: open.find { it.slot >= current } ?: open.firstOrNull()
    }

    private fun key(name: String) = stems(name).joinToString(" ").ifBlank { normalizeName(name) }
    private fun rounded(value: Double) = value.toBigDecimal().round(MathContext(6)).stripTrailingZeros()
    fun combine(lines: List<Ingredient>): List<Ingredient> {
        val result = mutableListOf<Ingredient>()
        for (line in lines) {
            val name = key(line.name)
            val same = result.indices.filter { key(result[it].name) == name }
            val amount = line.quantity
            if (amount == null) {
                if (same.isEmpty()) result.add(line)
                continue
            }
            val match = same.firstOrNull { result[it].quantity != null && Units.convert(amount, line.unit, result[it].unit) != null }
            val unknown = same.firstOrNull { result[it].quantity == null }
            when {
                match != null -> {
                    val previous = result[match]
                    val sum = previous.quantity!! + Units.convert(amount, line.unit, previous.unit)!!
                    result[match] = previous.copy(quantity = rounded(sum).toDouble())
                }
                unknown != null -> result[unknown] = result[unknown].copy(quantity = amount, unit = line.unit)
                else -> result.add(line)
            }
        }
        return result
    }

    fun shortages(start: LocalDate, meals: List<PlannedMeal>, recipes: List<Recipe>, items: List<Food>,
                  planner: CookingPlanner): WeekNeeds {
        val byId = recipes.associateBy { it.id }
        val lines = mutableListOf<Ingredient>()
        val starts = mutableSetOf<Int>()
        var count = 0
        for (meal in meals.sortedWith(compareBy<PlannedMeal> { it.day }.thenBy { it.slot }.thenBy { it.createdAt })) {
            if (meal.day < start || meal.day >= start.plusDays(7) || meal.cookedAt != null) continue
            val recipe = byId[meal.recipeId] ?: continue
            val scale = meal.scale(recipe)
            starts.add(lines.size)
            count++
            for (line in recipe.ingredients) lines.add(line.copy(quantity = line.quantity?.let { rounded(it * scale).toDouble() }))
        }
        if (lines.isEmpty()) return WeekNeeds(emptyList(), emptyList(), count)
        val plan = planner.plan(lines, items, mealStarts = starts)
        return WeekNeeds(combine(plan.missing), plan.checks, count)
    }

    fun withoutPlanNote(note: String) = note.replace(Regex("""(?i)(^|;\s*)plus [^;]+ for planned meals\s*$"""), "")

    // Checked groceries also cover demand. Only unchecked rows can be changed.
    fun gap(missing: List<Ingredient>, items: List<Food>, placement: Placement): ListGap {
        val original = items.filter { it.shopping }.associateBy { it.id }
        val rows = original.values.sortedWith(compareBy<Food> { it.createdAt }.thenBy { it.id }).toMutableList()
        val extras = mutableMapOf<Int, MutableList<String>>()
        var covered = 0
        for (need in missing) {
            val same = rows.indices.filter { key(rows[it].name) == key(need.name) }
            fun add(quantity: BigDecimal?) {
                rows.add(Food(name = need.name, quantity = quantity ?: BigDecimal.ONE, unit = need.unit,
                    category = Aisles.guess(need.name).orEmpty(), shopping = true, source = "meal-plan",
                    place = placement.suggest(need.name) ?: Place.Pantry, unspecified = quantity == null))
            }
            if (need.quantity == null) {
                if (same.isEmpty()) add(null) else covered++
                continue
            }
            val comparable = same.filter { !rows[it].unspecified && Units.convert(1.0, rows[it].unit, need.unit) != null }
            val left = need.quantity - comparable.sumOf { Units.convert(rows[it].quantity.toDouble(), rows[it].unit, need.unit)!! }
            val open = comparable.firstOrNull { !rows[it].checked }
            val unknown = same.firstOrNull { !rows[it].checked && rows[it].unspecified }
            val other = same.firstOrNull { !rows[it].checked }
            when {
                left <= CookingPlanner.EPS -> covered++
                open != null -> {
                    val row = rows[open]
                    val total = row.quantity.toDouble() + Units.convert(left, need.unit, row.unit)!!
                    // Re-converting a six-digit top-up can leave a tiny apparent
                    // deficit. Never reduce an existing quantity or offer a no-op.
                    val next = rounded(total)
                    if (next <= row.quantity) covered++ else rows[open] = row.copy(quantity = next)
                }
                unknown != null -> rows[unknown] = rows[unknown].copy(quantity = rounded(left), unit = need.unit, unspecified = false)
                other != null -> extras.getOrPut(other) { mutableListOf() }.add(Units.amount(rounded(left).toDouble(), need.unit))
                else -> add(rounded(left))
            }
        }
        for ((index, amounts) in extras) {
            val row = rows[index]
            val userNote = withoutPlanNote(row.note)
            val note = listOf(userNote, "plus ${amounts.joinToString(" and ")} for planned meals")
                .filter(String::isNotBlank).joinToString("; ")
            if (note == row.note) covered += amounts.size else rows[index] = row.copy(note = note)
        }
        // Several needs can update the same row, including via its note.
        val changes = rows.filter { it != original[it.id] }
        val added = rows.size - original.size
        return ListGap(missing.size, covered, changes, WeekShopResult(added, changes.size - added))
    }
}

internal fun SQLiteDatabase.addMealPlanning() {
    execSQL("ALTER TABLE food ADD COLUMN note TEXT NOT NULL DEFAULT ''")
    execSQL("ALTER TABLE food ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
    execSQL("ALTER TABLE cook ADD COLUMN mealId TEXT")
    execSQL("""CREATE TABLE meals (id TEXT PRIMARY KEY NOT NULL, recipeId TEXT NOT NULL,
        day TEXT NOT NULL, slot TEXT NOT NULL, servings INTEGER, note TEXT NOT NULL,
        cookedAt INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)""")
}

internal fun KitchenStore.meals() = readableDatabase.mealRows()

internal fun SQLiteDatabase.mealRows(day: LocalDate? = null) = rawQuery(
    "SELECT id,recipeId,day,slot,servings,note,cookedAt,createdAt,updatedAt FROM meals" +
        (if (day != null) " WHERE day=?" else "") + " ORDER BY day,createdAt,id", day?.let { arrayOf(it.toString()) }
).use { cursor ->
    buildList {
        while (cursor.moveToNext()) add(PlannedMeal(cursor.getString(1), LocalDate.parse(cursor.getString(2)),
            MealSlot.valueOf(cursor.getString(3)), if (cursor.isNull(4)) null else cursor.getInt(4), cursor.getString(5),
            if (cursor.isNull(6)) null else cursor.getLong(6), cursor.getString(0), cursor.getLong(7), cursor.getLong(8)))
    }.sortedWith(compareBy<PlannedMeal> { it.day }.thenBy { it.slot })
}

internal fun KitchenStore.saveMeal(meal: PlannedMeal) {
    require(meal.servings == null || meal.servings > 0)
    writableDatabase.replaceOrThrow("meals", null, ContentValues().apply {
        put("id", meal.id)
        put("recipeId", meal.recipeId)
        put("day", meal.day.toString())
        put("slot", meal.slot.name)
        put("servings", meal.servings)
        put("note", meal.note)
        put("cookedAt", meal.cookedAt)
        put("createdAt", meal.createdAt)
        put("updatedAt", meal.updatedAt)
    })
}

internal fun KitchenStore.addWeek(start: LocalDate, placement: Placement) = writableDatabase.transaction {
    val stock = items()
    val needs = MealPlanner.shortages(start, meals(), recipes(), stock, planner)
    val gap = MealPlanner.gap(needs.missing, stock, placement)
    gap.changes.forEach { save(it) }
    gap.result
}

internal data class PlanTarget(val day: LocalDate, val slot: MealSlot)
internal sealed interface PlanSource {
    data class Recipe(val id: String) : PlanSource
    data class Meal(val id: String) : PlanSource
}

private val marks = Regex("\\p{M}+")
internal fun foldDiacritics(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "")

internal fun List<Recipe>.plannerChoices(search: String): List<Recipe> {
    val query = foldDiacritics(search.trim())
    return filter { query.isEmpty() || foldDiacritics(it.title).contains(query, ignoreCase = true) }
        .sortedWith(compareByDescending<Recipe> { it.favorited }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
}

// Re-read the source in the write transaction. A drag may outlive a
// refresh, and moving a meal should only change its schedule.
internal fun KitchenStore.dropPlan(source: PlanSource, target: PlanTarget): PlannedMeal? {
    var saved: PlannedMeal? = null
    writableDatabase.transaction {
        val next = when (source) {
            is PlanSource.Recipe -> {
                val recipe = recipes().find { it.id == source.id } ?: return@transaction
                PlannedMeal(recipe.id, target.day, target.slot, recipe.servings)
            }
            is PlanSource.Meal -> {
                val meal = meals().find { it.id == source.id } ?: return@transaction
                if (meal.day == target.day && meal.slot == target.slot) return@transaction
                meal.copy(day = target.day, slot = target.slot, updatedAt = System.currentTimeMillis())
            }
        }
        saveMeal(next)
        saved = next
    }
    return saved
}
