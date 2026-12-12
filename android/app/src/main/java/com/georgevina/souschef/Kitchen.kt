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
) {
    val amount: String get() = quantity.stripTrailingZeros().toPlainString() + " " + unit
    fun asPurchase() = copy(id = UUID.randomUUID().toString(), shopping = true, expires = null, checked = false)
}

// Store decimal quantities as text so repeated additions do not accumulate rounding errors.
internal class KitchenStore(context: Context) : SQLiteOpenHelper(context, "kitchen.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE food (
            id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, quantity TEXT NOT NULL,
            unit TEXT NOT NULL, place TEXT NOT NULL, expires TEXT,
            shopping INTEGER NOT NULL, checked INTEGER NOT NULL,
            CHECK (shopping = 1 OR checked = 0)
        )""")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Missing migration from $oldVersion to $newVersion")
    }

    fun items(): List<Food> = readableDatabase.rawQuery(
        """SELECT id,name,quantity,unit,place,expires,shopping,checked FROM food
           ORDER BY checked, expires IS NULL, expires, name COLLATE NOCASE, id""", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Food(
                cursor.getString(0), cursor.getString(1), cursor.getString(2).toBigDecimal(),
                cursor.getString(3), Place.valueOf(cursor.getString(4)),
                cursor.getString(5)?.let(LocalDate::parse), cursor.getInt(6) == 1, cursor.getInt(7) == 1
            ))
        }
    }

    fun save(item: Food) {
        require(item.name.isNotBlank() && item.quantity.signum() > 0 && item.unit.isNotBlank())
        val values = ContentValues().apply {
            put("id", item.id)
            put("name", item.name.trim())
            put("quantity", item.quantity.toPlainString())
            put("unit", item.unit.trim())
            put("place", item.place.name)
            put("expires", item.expires?.toString())
            put("shopping", item.shopping)
            put("checked", item.checked)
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
                val index = stock.indexOfFirst {
                    it.name.equals(purchase.name, ignoreCase = true) && it.place == purchase.place &&
                        it.expires == purchase.expires && it.unit == purchase.unit
                }
                if (index < 0) {
                    val incoming = purchase.copy(shopping = false, checked = false)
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
    val busy: Boolean = false,
    val error: Boolean = false,
    val placement: Placement? = null,
)

class Kitchen(application: Application) : AndroidViewModel(application) {
    private val store = KitchenStore(application)
    private val mutable = MutableStateFlow(KitchenState())
    val state = mutable.asStateFlow()

    init { reload() }

    fun reload() = change {}
    fun save(item: Food) = change { save(item) }
    fun delete(item: Food) = change { remove(item) }
    fun putAway() = change { putAway() }

    private fun change(operation: KitchenStore.() -> Unit) {
        val before = mutable.value
        if (before.busy) return
        mutable.value = before.copy(busy = true)
        viewModelScope.launch {
            try {
                mutable.value = withContext(Dispatchers.IO) {
                    val rules = before.placement ?: Placement(getApplication<Application>().assets)
                    store.operation()
                    KitchenState(store.items(), placement = rules)
                }
            } catch (_: android.database.SQLException) {
                mutable.value = before.copy(busy = false, error = true)
            }
        }
    }

    override fun onCleared() = store.close()
}
