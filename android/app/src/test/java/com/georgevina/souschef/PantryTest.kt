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

    @Test fun remainingTimeUsesBothEndsOfTheWindowAndMarksOverdueLots() {
        assertEquals(1f, daysLeftFraction(-2, 3), .001f)
        assertEquals(.25f, daysLeftFraction(0, 3), .001f)
        assertEquals(.5f, daysLeftFraction(1, 3), .001f)
        assertEquals(1f, daysLeftFraction(3, 3), .001f)
        assertEquals(.08f, daysLeftFraction(0, 30), .001f)
    }

    @Test fun expiryTiesUseNaturalOrderAcrossTheListPanelAndReminder() {
        val batches = listOf(10, 3, 2, 12, 1, 9).map { Food(name = "Batch $it", expires = today) }
        val foods = batches + empty + milk.asPurchase() + milk.copy(expires = today.plusDays(4))
        val ordered = listOf(1, 2, 3, 9, 10, 12).map { "Batch $it" }
        assertEquals(ordered, pantryRows(foods, "", null, true, PantrySort.Recent, today, 3).map { it.name })
        assertEquals(ordered, PantryStats(KitchenState(items = foods), today, 3).expiring.map { it.name })
        assertTrue(expiryNotice(foods, today, 3)!!.body.startsWith("Batch 1, Batch 2, and Batch 3 expire today"))
    }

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

    @Test fun searchMatchesAccentsAndUsesNaturalOrderWithinEachPlace() {
        val two = Food(name = "Café 2", brand = "Côte", category = "Épicerie")
        val ten = Food(name = "Café 10")
        val cold = Food(name = "Café 1", place = Place.Fridge)
        val all = listOf(ten, cold, two, two.asPurchase())
        fun search(value: String) = pantryRows(all, value, null, false, PantrySort.Name, today, 3)
        assertEquals(listOf(two, ten, cold), search(" CAFE "))
        assertEquals(listOf(two), search("cote"))
        assertEquals(listOf(two), search("epicerie"))
        assertEquals(listOf(two, ten, cold), search("Café"))
    }

    @Test fun relativeDatesUseTheSameFiveDayCutoffAsExpiryLabel() {
        fun describe(days: Long) = pantryExpiry(today.plusDays(days), days)
        assertEquals("Expired 2d ago", describe(-2))
        assertEquals("Expires today", describe(0))
        assertEquals("Expires tomorrow", describe(1))
        assertEquals("2 days left", describe(2))
        assertEquals("5 days left", describe(5))
        assertEquals("Feb 7", describe(6))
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

    @Test fun pantrySuggestionsUseOnlyDistinctNamesAndExposePlacementReasons() {
        val names = listOf("Café", "Café", "Café dark", "Café light", "Café milk", "Café beans")
            .map { empty.copy(name = it) } + milk.copy(name = "Cafe A", shopping = true)
        assertEquals(emptyList<String>(), pantryNames(names, "C"))
        assertEquals(listOf("Café", "Café beans", "Café dark", "Café light"), pantryNames(names, "cafe"))
        assertEquals(listOf("Café beans", "Café dark", "Café light", "Café milk"), pantryNames(names, " CAFÉ "))
        val rules = Placement(app.assets)
        assertEquals(Placement.Suggestion(Place.Fridge, "milk"), rules.suggestion("Whole milk"))
        assertEquals(Placement.Suggestion(Place.Freezer, "ice"), rules.suggestion("Ice"))
        assertEquals(Placement.Suggestion(Place.Fridge, "Dairy"), rules.suggestion("XYZ", " Dairy "))
        assertNull(rules.suggestion("XYZ"))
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

    @Test fun refillsKeepPackageFactsWithTheirBarcode() {
        val upc = "049000028911"
        val stocked = empty.copy(barcode = upc, foodFactsJSON = """{"allergens":["milk"]}""")
        val other = milk.copy(barcode = "96385074")
        val equivalent = milk.copy(barcode = "0$upc")
        val picked = RefillMatch.best(listOf(stocked, other.copy(quantity = BigDecimal.ZERO, createdAt = 72)),
            "Milk", "", equivalent.barcode, "l")!!
        assertEquals(stocked, picked.target)
        assertEquals(stocked.foodFactsJSON, picked.apply(equivalent, false).foodFactsJSON)
        assertEquals(stocked.foodFactsJSON, picked.apply(milk, false).foodFactsJSON)
        assertNull(picked.apply(other, false).foodFactsJSON)
        assertNull(Refill(other, true).apply(stocked, false).foodFactsJSON)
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

    @Test fun editedCheckedRowsCannotReceiveAStaleQuantityOrAnotherKitchensDraft() {
        val original = Food(name = "Oats", quantity = 2.toBigDecimal(), unit = "bags", shopping = true, checked = true)
        val stable = Food(name = "Jam", shopping = true, checked = true)
        val drafts = listOf(Purchase(original).copy(amount = "3"), Purchase(stable).copy(
            place = Place.Fridge, expires = today.plusDays(7), amount = "4", unit = "jar"))
        KitchenStore(app).use { db ->
            db.save(stable)
            for (next in listOf(original.copy(name = "Rice"), original.copy(quantity = 6.toBigDecimal()),
                original.copy(unit = "g"), original.copy(note = "Whole"), original.copy(place = Place.Freezer),
                original.copy(expires = today), original.copy(recipeId = newId()), original.copy(category = "Pantry"),
                original.copy(unspecified = true), original.copy(checked = false))) {
                db.save(next)
                val before = db.items()
                assertThrows(CartChanged::class.java) { db.putAway(drafts) }
                assertEquals(before, db.items())
                val updated = drafts.reviewChanges(before.filter { it.checked }.map { Purchase(it) })
                assertEquals(drafts.last(), updated.single { it.id == stable.id })
                assertEquals(if (next.checked) Purchase(next) else null, updated.find { it.id == next.id })
            }
            db.save(original)
            val fromElsewhere = listOf(Purchase(original, "different"), drafts.last())
            assertThrows(CartChanged::class.java) { db.putAway(fromElsewhere) }
            assertEquals(setOf(stable, original), db.items().toSet())
            assertEquals(Purchase(original.copy(quantity = BigDecimal("2.00"))).original, drafts.first().original)
            db.putAway(drafts)
            assertEquals("3 bags", db.items().single { it.name == "Oats" }.amount)
            assertEquals("4 jar", db.items().single { it.name == "Jam" }.amount)
        }
    }

    @Test fun categorySymbolsRespectPrecedenceAndWholeWordIce() {
        assertEquals(R.drawable.food_dairy, Food(name = "Eggs", category = "Dairy").pantrySymbol())
        assertEquals(R.drawable.food_grain, Food(name = "Rice").pantrySymbol())
        assertEquals(R.drawable.food_leaf, Food(name = "Spices").pantrySymbol())
        assertEquals(R.drawable.widget_freezer, Food(name = "Ice cubes").pantrySymbol())
        assertEquals(R.drawable.food_basket, Food(name = "Mystery").pantrySymbol())
    }

    @Test fun storageChoicesMatchTheIosCatalogAndFixedDayExpiryShortcuts() {
        assertEquals(listOf("Count", "Weight", "Volume", "Packages", "Other"), Units.pickerGroups.map { it.first })
        assertEquals(Units.catalog.filterNot { it.kind in listOf("temperature", "time") }.toSet(),
            Units.pickerGroups.flatMap { it.second }.toSet())
        val leap = LocalDate.of(2028, 2, 28)
        assertEquals(listOf("2028-03-02", "2028-03-06", "2028-03-13", "2028-03-29", "2028-08-28"),
            expiryShortcuts.map { leap.plusDays(it.second).toString() })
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
