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
class FoodEditTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val row = Food(name = "Tea", shopping = true, unit = "box", note = "Green")
    private val before = FoodReview("local", row)

    @Test fun mergesIndependentEditsAndKeepsAllUneditableFields() {
        KitchenStore(app).use { db ->
            val other = row.copy(checked = true, quantity = 3.toBigDecimal(), recipeId = newId(),
                source = "from-recipe", brand = "Peak", barcode = "123", category = "Beverages",
                nutritionJSON = """{"extra":true}""", foodFactsJSON = """{"label":3}""")
            db.save(other)
            db.saveReviewedFood("local", before, row.copy(note = "Mint", place = Place.Fridge))
            assertEquals(other.copy(note = "Mint", place = Place.Fridge), db.items().single())
            db.saveReviewedFood("local", before, row.copy(note = "Mint"))
            assertEquals(other.copy(note = "Mint", place = Place.Fridge), db.items().single())
        }
    }

    @Test fun quantityAndUnitConflictAsOneAndApprovalDoesNotCoverLaterChanges() {
        KitchenStore(app).use { db ->
            val other = row.copy(quantity = 4.toBigDecimal())
            val draft = row.copy(unit = "bag")
            db.save(other)
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("local", before, draft) }
            val later = other.copy(checked = true, note = "Black", quantity = 6.toBigDecimal())
            db.save(later)
            assertThrows(FoodChanged::class.java) {
                db.saveReviewedFood("local", before, draft, decision = GroceryDecision(other.foodVersion("local"), true))
            }
            assertEquals(later, db.items().single())
            db.saveReviewedFood("local", before, draft, decision = GroceryDecision(later.foodVersion("local"), true))
            assertEquals(draft.copy(checked = true, note = "Black"), db.items().single())
        }
    }

    @Test fun choosingHouseholdKeepsSeparateDraftFieldsAndRequiresTheReviewedVersion() {
        KitchenStore(app).use { db ->
            val other = row.copy(quantity = 4.toBigDecimal(), note = "Black")
            val draft = row.copy(unit = "bag", note = "Mint", category = "Beverages")
            val decision = GroceryDecision(other.foodVersion("local"), false)
            db.save(row)
            assertThrows(FoodChanged::class.java) {
                db.saveReviewedFood("local", before, draft, decision = decision)
            }
            db.save(other)
            db.saveReviewedFood("local", before, draft, decision = decision)
            assertEquals(other.copy(category = "Beverages"), db.items().single())
        }
    }

    @Test fun checkingTwiceKeepsNewDetailsAndNeverResurrectsStockedGroceries() {
        KitchenStore(app).use { db ->
            val live = row.copy(unit = "", unspecified = true, note = "Bergamot")
            db.save(live)
            repeat(2) { db.markBought("local", row) }
            assertEquals(live.copy(checked = true), db.items().single())
            db.putAway()
            val stock = db.items().single()
            assertFalse(stock.shopping)
            assertThrows(FoodChanged::class.java) { db.markBought("local", row) }
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("local", before, row) }
            assertEquals(stock, db.items().single())
        }
    }

    @Test fun cannotMoveAnEditBetweenListsKitchensOrRows() {
        KitchenStore(app).use { db ->
            db.save(row)
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("local", null, row) }
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("elsewhere", before, row) }
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("local", before.copy(scope = "other"), row) }
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("local", before.copy(id = newId()), row) }
            assertThrows(FoodChanged::class.java) { db.saveReviewedFood("local", before, row.copy(shopping = false)) }
            assertThrows(FoodChanged::class.java) { db.markBought("other", row) }
            assertEquals(row, db.items().single())
        }
    }

    @Test fun addByNameMatchesQuickEntryAndNeverCopiesPrivateLotDetailsOrReplacesExistingGroceries() {
        val rules = Placement(app.assets)
        val lot = Food(name = "Milk", note = "Opened yesterday", brand = "Farm", barcode = "01234",
            unit = "ml", quantity = 250.toBigDecimal(), expires = LocalDate.now())
        val listed = lot.asPurchase().copy(checked = true)
        KitchenStore(app).use { db ->
            db.save(lot)
            db.save(listed)
            assertThrows(FoodChanged::class.java) { db.addToList("elsewhere", lot, rules) }
            assertThrows(FoodChanged::class.java) { db.addToList("local", lot.copy(note = ""), rules) }
            assertThrows(FoodChanged::class.java) { db.addToList("local", listed, rules) }
            assertEquals(setOf(lot, listed), db.items().toSet())
            db.addToList("local", lot, rules)
            val added = db.items().single { it.shopping && !it.checked }
            assertEquals(shoppingEntry("Milk", rules).copy(id = added.id, createdAt = added.createdAt), added)
            assertTrue(added.unspecified)
            assertEquals(setOf(lot, listed, added), db.items().toSet())
            db.copyToList("local", lot)
            val copy = db.items().single { it.shopping && !it.checked && it.id != added.id }
            assertEquals("250 ml", copy.amount)
            assertEquals(lot.note, copy.note)
        }
    }

    @Test fun staleBatchCannotChangeNutritionWastePhotosOrPurchase() {
        KitchenStore(app).use { db ->
            val old = row.copy(shopping = false, expires = LocalDate.now().minusDays(1))
            val second = old.copy(id = newId())
            val new = old.copy(quantity = 8.toBigDecimal())
            db.save(second)
            db.save(new)
            val zero = old.copy(quantity = 0.toBigDecimal(), nutritionJSON = "{}", photo = "missing")
            assertThrows(FoodChanged::class.java) {
                db.saveReviewedFood("local", FoodReview("local", old), zero, true)
            }
            assertThrows(FoodChanged::class.java) { db.copyToList("local", old) }
            assertTrue(db.outcomes().isEmpty())
            assertEquals(setOf(second, new), db.items().toSet())
            db.remove(new)
            assertThrows(FoodChanged::class.java) {
                db.saveReviewedFood("local", FoodReview("local", old), old.adjust(true))
            }
            assertEquals(second, db.items().single())
        }
    }
}
