package com.georgevina.souschef

import android.app.Application
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KitchenTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun stockCheckedPurchasesOnceAndPreserveLotsAcrossReopen() {
        val milk = Food(name = "Milk", quantity = "0.1".toBigDecimal(), unit = "L", place = Place.Fridge)
        val pending = milk.asPurchase()
        KitchenStore(context).use { db ->
            db.save(milk)
            db.save(pending)
            val bought = pending.copy(checked = true)
            for (row in listOf(bought, bought.copy(name = "milk"), bought.copy(unit = "ml"),
                bought.copy(place = Place.Freezer), bought.copy(expires = LocalDate.of(2030, 1, 1)))) {
                db.save(row.copy(id = java.util.UUID.randomUUID().toString()))
            }
            db.putAway()
            db.putAway()
        }
        KitchenStore(context).use { db ->
            assertEquals(7, db.items().size)
            assertEquals(pending, db.items().single { it.shopping })
            assertEquals(milk, db.items().single { it.id == milk.id })
            val lots = db.items().filter { !it.shopping && it.unit == "L" && it.place == Place.Fridge && it.expires == null }
            assertEquals(3, lots.size)
            assertEquals("0.3", lots.sumOf { it.quantity }.toPlainString())
            assertTrue(db.items().none { it.checked })
            db.remove(pending)
            assertEquals(6, db.items().size)
        }
    }

    @Test fun failedStockingRollsBackEveryItem() {
        KitchenStore(context).use { db ->
            listOf("Apples", "Bananas").forEach {
                db.save(Food(name = it, shopping = true, checked = true))
            }
            val before = db.items()
            db.writableDatabase.execSQL("""CREATE TRIGGER fail_stock BEFORE INSERT ON food
                WHEN NEW.name = 'Bananas' AND NEW.shopping = 0
                BEGIN SELECT RAISE(ABORT, 'Simulated failure'); END""")
            assertThrows(android.database.SQLException::class.java) { db.putAway() }
            assertEquals(before, db.items())
        }
    }

    @Test fun suggestLocationsFromSharedRules() {
        val placement = Placement(context.assets)
        assertEquals(Place.Fridge, placement.suggest("Milk"))
        assertEquals(Place.Pantry, placement.suggest("Evaporated milk"))
        assertEquals(Place.Freezer, placement.suggest("Frozen spinach"))
        assertEquals(Place.Pantry, placement.suggest("Peanut butter"))
        assertEquals(Place.Fridge, placement.suggest("Yogurt with granola"))
        assertNull(placement.suggest("Unknown"))
    }

    @Test fun rejectInvalidQuantities() {
        listOf("0", "-1", "3e9", "1,2.4", "abc", "", ".").forEach { assertNull(amountFrom(it)) }
        assertEquals("1.25", amountFrom("1,25")?.toPlainString())
    }
}
