package com.georgevina.souschef

import android.app.Application
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PantryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.parse("2030-02-01")
    private val milk = Food(name = "Milk", brand = "Hill", unit = "L", category = "Dairy",
        place = Place.Fridge, expires = today, createdAt = 50)
    private val empty = milk.copy(quantity = BigDecimal.ZERO, expires = null)

    @Test fun dateWindowSearchAndSortRespectStockAndLocalCalendarDays() {
        val cheese = milk.copy(name = "Cheese", createdAt = 10, expires = today.plusDays(3))
        val yogurt = milk.copy(name = "Yogurt", createdAt = 1, expires = today.minusDays(1))
        val all = listOf(empty.copy(name = "Butter", expires = today), milk, cheese, yogurt, milk.asPurchase())
        fun rows(sort: PantrySort, query: String = "", soon: Boolean = false, days: Int = 3) =
            pantryRows(all, query, Place.Fridge, soon, sort, today, days).map { it.name }
        assertEquals(listOf("Cheese", "Milk", "Yogurt", "Butter"), rows(PantrySort.Name, "DAIRY"))
        assertEquals(listOf("Milk", "Cheese", "Yogurt", "Butter"), rows(PantrySort.Recent, "hill"))
        assertEquals(listOf("Yogurt", "Milk", "Cheese", "Butter"), rows(PantrySort.Expiry))
        assertEquals(listOf("Yogurt", "Milk", "Cheese"), rows(PantrySort.Name, soon = true))
        assertEquals(listOf("Yogurt", "Milk"), rows(PantrySort.Name, soon = true, days = 2))
        assertTrue(pantryRows(all, "", Place.Freezer, false, PantrySort.Name, today, 1).isEmpty())
    }

    @Test fun emptyingDatedFoodCountsOnceAndRequiresAPastDateDecision() {
        KitchenStore(app).use { db ->
            db.save(milk)
            db.saveEdit(milk.adjust(false), today = today)
            db.saveEdit(milk.adjust(false), today = today)
            assertEquals(empty, db.items().single())
            assertEquals("This month · 1 used · 0 thrown away", db.outcomes().tally(today))
            val past = milk.copy(expires = today.minusDays(1))
            db.saveEdit(past)
            assertThrows(android.database.SQLException::class.java) { db.saveEdit(past.adjust(false), today = today) }
            assertEquals(past, db.items().single())
            db.saveEdit(past.adjust(false), true, today)
            db.saveEdit(empty.adjust(true))
            db.saveEdit(empty)
            assertEquals("This month · 1 used · 1 thrown away", db.outcomes().tally(today))
            assertNull(db.outcomes().tally(today.minusDays(1)))
            assertNull(db.items().single().expires)
        }
    }

    @Test fun anOutcomeCannotCommitWhenStockFails() {
        KitchenStore(app).use { db ->
            db.save(milk)
            db.writableDatabase.execSQL("""CREATE TRIGGER stop BEFORE INSERT ON food
                BEGIN SELECT RAISE(ABORT,'storage full'); END""")
            assertThrows(android.database.SQLException::class.java) { db.saveEdit(milk.adjust(false), today = today) }
            assertTrue(db.outcomes().isEmpty())
            assertEquals(milk, db.items().single())
        }
    }

    @Test fun refillConfidenceProtectsDifferentFoodsAndUnits() {
        fun pick(name: String, vararg items: Food, unit: String = "l", code: String = "") =
            RefillMatch.best(items.toList(), name, "", code, unit)
        assertTrue(pick("Milks", empty.copy(name = "Hill Milk"))!!.defaultOn)
        assertFalse(pick("Milk", milk, unit = "liters")!!.defaultOn)
        assertNull(pick("Milk", milk, unit = "kg"))
        assertTrue(pick("Milk", empty, unit = "kg")!!.defaultOn)
        assertTrue(pick("Other", empty.copy(barcode = "000012"), code = "000012")!!.strong)
        assertFalse(pick("Whole Milk", empty)!!.strong)
        assertNull(pick("Whole Milk", milk))
        assertNull(pick("Milk", empty.copy(name = "Oat milk")))
        assertNull(pick("Milk", empty.copy(name = "Whole milk"), empty.copy(name = "Oat milk")))
        val incoming = milk.copy(brand = "Lake", place = Place.Pantry, expires = today.plusDays(2))
        val refill = pick("Milk", milk)!!.apply(incoming, false)
        assertEquals(milk.copy(quantity = BigDecimal(2)), refill)
        assertEquals(incoming, pick("Milk", empty)!!.apply(incoming, true))
        assertEquals("50 g", empty.copy(unit = "g").adjust(true).amount)
        assertEquals("0 ml", milk.copy(unit = "ml").adjust(false).amount)
    }

    @Test fun shoppingReusesTheNewestEmptyItemAndKeepsItsIdentity() {
        KitchenStore(app).use { db ->
            db.save(empty.copy(id = newId(), createdAt = 25))
            db.save(empty)
            db.save(milk.asPurchase().copy(name = "Milks", checked = true, expires = today))
            db.putAway()
            db.putAway()
            assertEquals(2, db.items().size)
            assertEquals(milk, db.items().single { !it.out })
        }
    }

    @Test fun purchaseReviewIsAnAtomicSnapshotOfCheckedItems() {
        val first = milk.asPurchase().copy(checked = true, note = "Whole; plus 1 L for planned meals")
        val second = Food(name = "Flour", shopping = true, checked = true, unit = "", unspecified = true)
        val skip = Food(name = "Lemons", shopping = true)
        val reviewed = listOf(Purchase(first).copy(amount = "2.5", expires = today),
            Purchase(second).copy(unit = "g", amount = "500", place = Place.Freezer))
        KitchenStore(app).use { db ->
            listOf(first, second, skip).forEach(db::save)
            val before = db.items()
            for (wrong in listOf(reviewed.take(1), reviewed + reviewed.first(),
                listOf(reviewed.first(), reviewed.last().copy(amount = "0")))) {
                assertThrows(android.database.SQLException::class.java) { db.putAway(wrong) }
                assertEquals(before, db.items())
            }
            db.putAway(reviewed)
            val after = db.items()
            assertEquals(skip, after.single { it.shopping })
            assertEquals("Whole", after.single { it.name == "Milk" }.note)
            assertEquals("2.5 L", after.single { it.name == "Milk" && it.expires == today }.amount)
            assertEquals("500 g", after.single { it.place == Place.Freezer }.amount)
            assertThrows(android.database.SQLException::class.java) { db.putAway(reviewed) }
            assertEquals(after, db.items())
        }
    }

    @Test fun placementTriesNameThenCategoryAndKeepsUnknownShoppingAmount() {
        val rules = Placement(app.assets)
        assertEquals(Place.Fridge, rules.suggest("Milk", "Frozen"))
        assertEquals(Place.Freezer, rules.suggest("Unlisted fixture", "Frozen"))
        val item = Food(name = "Unlisted fixture", shopping = true, category = "Dairy", unit = "", unspecified = true)
        val row = CloudRecords.toFood(CloudRecords.food(item), placement = rules)
        assertTrue(row.unspecified)
        assertEquals(Place.Fridge, row.place)
        assertEquals("each", Purchase(row).unit)
        assertEquals("1", Purchase(row).amount)
    }
}
