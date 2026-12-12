package com.georgevina.souschef

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Place { Pantry, Fridge, Freezer }

data class Food(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val quantity: BigDecimal = BigDecimal.ONE,
    val unit: String = "each",
    val place: Place = Place.Pantry,
    val expires: LocalDate? = null,
    val shopping: Boolean = false,
    val checked: Boolean = false,
    val recipeId: String? = null,
    val unspecified: Boolean = false,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
) {
    val amount: String get() = if (unspecified) unit else (quantity.stripTrailingZeros().toPlainString() + " " + unit).trim()
    fun asPurchase() = copy(id = UUID.randomUUID().toString(), shopping = true, expires = null, checked = false, createdAt = System.currentTimeMillis())
}

// Store decimal quantities as text so repeated additions do not accumulate rounding errors.
internal class KitchenStore(context: Context) : SQLiteOpenHelper(context, "kitchen.db", null, 3) {
    internal val planner by lazy { CookingPlanner(IngredientMatch(context.assets)) }

    override fun onCreate(db: SQLiteDatabase) {
        db.createRecipeTable()
        db.createCookTable()
        db.execSQL("""CREATE TABLE food (
            id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, quantity TEXT NOT NULL,
            unit TEXT NOT NULL, place TEXT NOT NULL, expires TEXT,
            shopping INTEGER NOT NULL, checked INTEGER NOT NULL,
            recipeId TEXT, unspecified INTEGER NOT NULL DEFAULT 0,
            CHECK (shopping = 1 OR checked = 0)
        )""")
        db.addMealPlanning()
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE food ADD COLUMN recipeId TEXT")
            db.execSQL("ALTER TABLE food ADD COLUMN unspecified INTEGER NOT NULL DEFAULT 0")
            db.createRecipeTable()
            db.createCookTable()
        }
        if (oldVersion < 3) db.addMealPlanning()
    }

    fun items(): List<Food> = readableDatabase.rawQuery(
        """SELECT id,name,quantity,unit,place,expires,shopping,checked,recipeId,unspecified,note,createdAt FROM food
           ORDER BY checked, expires IS NULL, expires, name COLLATE NOCASE, id""", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Food(
                cursor.getString(0), cursor.getString(1), cursor.getString(2).toBigDecimal(),
                cursor.getString(3), Place.valueOf(cursor.getString(4)),
                cursor.getString(5)?.let(LocalDate::parse), cursor.getInt(6) == 1, cursor.getInt(7) == 1,
                cursor.getString(8), cursor.getInt(9) == 1, cursor.getString(10), cursor.getLong(11)
            ))
        }
    }

    fun save(item: Food) {
        require(item.name.isNotBlank() && item.quantity.signum() > 0 && (item.shopping || item.unit.isNotBlank() && !item.unspecified))
        val values = ContentValues().apply {
            put("id", item.id)
            put("name", item.name.trim())
            put("quantity", item.quantity.toPlainString())
            put("unit", item.unit.trim())
            put("place", item.place.name)
            put("expires", item.expires?.toString())
            put("shopping", item.shopping)
            put("checked", item.checked)
            put("recipeId", item.recipeId)
            put("unspecified", item.unspecified)
            put("note", item.note)
            put("createdAt", item.createdAt)
        }
        writableDatabase.replaceOrThrow("food", null, values)
    }

    fun remove(item: Food) {
        writableDatabase.delete("food", "id = ?", arrayOf(item.id))
    }

    // Re-read inside the transaction. A repeated tap can't stock a purchase twice.
    // Keep distinct lots separate if their dates, locations or units differ.
    fun putAway() {
        writableDatabase.transaction {
            val all = items()
            val stock = all.filterNot { it.shopping }.toMutableList()
            for (purchase in all.filter { it.shopping && it.checked }) {
                val unit = purchase.unit.ifBlank { "each" }
                val index = stock.indexOfFirst {
                    it.name.equals(purchase.name, ignoreCase = true) && it.place == purchase.place &&
                        it.expires == purchase.expires && it.unit == unit
                }
                if (index < 0) {
                    val incoming = purchase.copy(shopping = false, checked = false, unit = unit, recipeId = null, unspecified = false)
                    save(incoming)
                    stock.add(incoming)
                } else {
                    val previous = stock[index]
                    stock[index] = previous.copy(quantity = previous.quantity + purchase.quantity)
                    save(stock[index])
                    remove(purchase)
                }
            }
        }
    }
}

data class KitchenState(
    val items: List<Food> = emptyList(),
    val recipes: List<Recipe> = emptyList(),
    val plans: Map<String, CookingPlan> = emptyMap(),
    val session: CookSession? = null,
    val meals: List<PlannedMeal> = emptyList(),
    val busy: Boolean = false,
    val error: Boolean = false,
    val placement: Placement? = null,
)

class Kitchen(application: Application) : AndroidViewModel(application) {
    private val store = KitchenStore(application)
    private val mutable = MutableStateFlow(KitchenState())
    val state = mutable.asStateFlow()

    init { reload() }

    internal fun preview(recipe: Recipe, scale: Double, items: List<Food>) =
        store.planner.plan(recipe.ingredients, items, scale)

    internal fun applyPlan(recipe: Recipe, scale: Double, preview: CookingPlan, cook: Boolean,
                           addMissing: Boolean, done: (Int) -> Unit) {
        val rules = mutable.value.placement ?: return
        var changes = 0
        change({ done(changes) }) { changes = this.applyPlan(recipe, scale, preview, cook, addMissing, rules) }
    }

    fun session(next: CookSession?) = change(sessionOnly = true) {
        updateSession(next?.copy(touchedAt = System.currentTimeMillis()))
    }

    fun saveMeal(meal: PlannedMeal, done: () -> Unit = {}) = change(done) {
        writableDatabase.transaction {
            this@change.saveMeal(meal.copy(updatedAt = System.currentTimeMillis()))
            val current = cookSession()
            if (current?.mealId == meal.id) {
                val recipe = recipes().find { it.id == meal.recipeId }
                if (meal.cookedAt != null || recipe == null) updateSession(null)
                else updateSession(current.copy(scale = meal.scale(recipe)))
            }
        }
    }

    fun removeMeal(id: String, done: () -> Unit) = change(done) {
        writableDatabase.transaction {
            delete("meals", "id = ?", arrayOf(id))
            execSQL("UPDATE cook SET mealId = NULL WHERE mealId = ?", arrayOf(id))
        }
    }

    internal fun week(start: LocalDate, state: KitchenState) =
        MealPlanner.shortages(start, state.meals, state.recipes, state.items, store.planner)

    fun shopWeek(start: LocalDate) = change {
        addWeek(start, requireNotNull(mutable.value.placement))
    }

    fun reload() = change {}
    fun save(item: Food) = change { save(item) }
    fun delete(item: Food) = change { remove(item) }
    fun putAway() = change { putAway() }
    fun saveRecipe(recipe: Recipe, onSuccess: () -> Unit = {}) = change(onSuccess) {
        this.saveRecipe(recipe.copy(updatedAt = System.currentTimeMillis()))
    }
    fun removeRecipe(id: String, onSuccess: () -> Unit) = change(onSuccess) { removeRecipe(id) }

    private fun change(onSuccess: () -> Unit = {}, sessionOnly: Boolean = false, operation: KitchenStore.() -> Unit) {
        val before = mutable.value
        if (before.busy) return
        mutable.value = before.copy(busy = true)
        viewModelScope.launch {
            try {
                mutable.value = withContext(Dispatchers.IO) {
                    val rules = before.placement ?: Placement(getApplication<Application>().assets)
                    store.operation()
                    if (sessionOnly && !before.error) return@withContext before.copy(session = store.cookSession())
                    val items = store.items()
                    val recipes = store.recipes()
                    val plans = recipes.associate { it.id to store.planner.plan(it.ingredients, items) }
                    KitchenState(items, recipes, plans, store.cookSession(), store.meals(), placement = rules)
                }
                onSuccess()
            } catch (_: org.json.JSONException) {
                mutable.value = before.copy(busy = false, error = true)
            } catch (_: android.database.SQLException) {
                mutable.value = before.copy(busy = false, error = true)
            }
        }
    }

    override fun onCleared() = store.close()
}
