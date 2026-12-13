package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CookingTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val placement by lazy { Placement(context.assets) }
    private val planner by lazy { CookingPlanner(IngredientMatch(context.assets)) }

    @Test fun oldestFirstWithConversionsLinksAndManualChecks() {
        val milk = Food(name = "Whole milk", unit = "L")
        val first = milk.copy(id = newId(), expires = LocalDate.parse("2030-01-01"))
        val lines = listOf(Ingredient("Milk", 750.0, "ml", mappingLabel = "Whole milk"), Ingredient("Salt", note = "optional"))
        val plan = planner.plan(lines, listOf(milk, first), 2.0)
        assertTrue(plan.ready)
        assertEquals(listOf(Deduction(first, 0.0), Deduction(milk, 0.5)), plan.deductions)
        assertEquals(1, plan.availableCount)
        val unknown = planner.plan(listOf(Ingredient("milk", 100.0, "g")), listOf(milk))
        assertEquals(1, unknown.checks.size)
        assertTrue(unknown.missing.isEmpty() && unknown.deductions.isEmpty())
        val packageLot = Food(name = "Flour", unit = "lb")
        val rounded = planner.plan(listOf(Ingredient("Flour", 454.0, "g")), listOf(packageLot))
        assertTrue(rounded.ready)
        assertEquals(0.0, rounded.deductions.single().remaining, 0.00001)
    }

    @Test fun reuseEggPartsOnlyWithinOneMeal() {
        val eggs = Food(name = "Brown eggs", quantity = 4.toBigDecimal())
        val lines = listOf(Ingredient("egg yolks", 1.5, "each"), Ingredient("egg whites", 2.0, "each"))
        val together = planner.plan(lines, listOf(eggs))
        assertTrue(together.ready)
        assertEquals(2.0, together.deductions.single().quantity, 0.001)
        val separate = planner.plan(lines, listOf(eggs), mealStarts = setOf(1))
        assertEquals(4.0, separate.deductions.single().quantity, 0.001)
    }

    @Test fun shortagesTopUpOnlyUncheckedRowsFromTheSameRecipe() {
        KitchenStore(context).use { store ->
            val recipe = Recipe(title = "Soup", ingredients = listOf(Ingredient("Carrots", 2.0, "each"),
                Ingredient("carrot", 1.0, "each"), Ingredient("Cream")))
            val manual = Food(name = "Carrots", shopping = true)
            store.save(manual)
            store.saveRecipe(recipe)
            fun add(scale: Double) = store.applyPlan(recipe, scale, planner.plan(recipe.ingredients, store.items(), scale),
                false, true, placement)
            assertEquals(2, add(1.0))
            assertEquals(0, add(1.0))
            assertEquals(1, add(2.0))
            val carrots = store.items().single { it.name == "Carrots" && it.recipeId != null }
            assertEquals("6 each", carrots.amount)
            assertTrue(store.items().single { it.name == "Cream" }.unspecified)
            store.save(carrots.copy(checked = true))
            assertEquals(1, add(1.0))
            assertTrue(manual in store.items())
            assertEquals(4, store.items().size)
        }
    }

    @Test fun replacingAnIdenticalMealOrChangingTheReviewCannotSpendStock() {
        val rice = Food(name = "Rice", quantity = 300.toBigDecimal(), unit = "g")
        val recipe = Recipe(title = "Rice bowl", ingredients = listOf(Ingredient("Rice", 100.0, "g"), Ingredient("Egg")))
        val meal = PlannedMeal(recipe.id, LocalDate.now())
        val second = meal.copy(id = newId(), slot = MealSlot.Lunch)
        val cook = CookSession(recipe.id, 1.0, page = 1, mealId = meal.id)
        val review = CookReview("local", cook, meal)
        KitchenStore(context).use { store ->
            store.save(rice)
            store.saveRecipe(recipe)
            store.saveMeal(meal)
            store.saveMeal(second)
            val preview = planner.plan(recipe.ingredients, store.items())
            fun finish(expected: CookReview) = store.applyPlan(recipe, 1.0, preview, true, true, placement, true, expected)
            fun rejected(expected: CookReview = review) {
                assertThrows(StalePlan::class.java) { finish(expected) }
                assertEquals(listOf(rice), store.items())
                assertNull(store.storedRecipe(recipe.id)?.lastCookedAt)
                assertTrue(store.meals().all { it.cookedAt == null })
            }
            store.updateSession(cook)
            rejected(review.copy(kitchen = "another"))
            store.updateSession(cook.copy(mealId = second.id))
            rejected()
            store.updateSession(cook.copy(addMissing = false))
            rejected()
            store.updateSession(cook.copy(showing = false, page = 2))
            rejected()
            store.updateSession(cook)
            val moved = meal.copy(day = meal.day.plusDays(2))
            store.saveMeal(moved)
            rejected()
            assertEquals(1, finish(review.copy(meal = moved)))
            assertEquals("200 g", store.items().single { !it.shopping }.amount)
            assertNull(store.meals().single { it.id == second.id }.cookedAt)
            assertNotNull(store.meals().single { it.id == meal.id }.cookedAt)
            assertEquals(1, store.cookSession()?.added)
        }
    }

    @Test fun staleTimersCloseAndResumeCannotReplaceOrReviveAnotherCook() {
        val recipe = Recipe(title = "Toast")
        val meal = PlannedMeal(recipe.id, LocalDate.now())
        val original = CookSession(recipe.id, 1.0, page = 2)
        val state = KitchenState(recipes = listOf(recipe), meals = listOf(meal), session = original)
        val timer = CookTimer("Rest", 600)
        val timed = original.add(timer)
        KitchenStore(context).use { db ->
            db.saveRecipe(recipe)
            db.saveMeal(meal)
            db.updateSession(timed)
            assertThrows(StalePlan::class.java) { db.saveCookProgress(state, null) }
            assertThrows(StalePlan::class.java) { db.saveCookProgress(state, original.copy(page = 1)) }
            assertEquals(timed, db.cookSession())
            assertThrows(StalePlan::class.java) {
                db.saveCookProgress(state.copy(session = timed, selected = "other"), null)
            }
            db.updateSession(null)
            assertThrows(StalePlan::class.java) { db.saveCookProgress(state, timed) }
            assertNull(db.cookSession())
            db.saveMeal(meal.copy(cookedAt = System.currentTimeMillis()))
            assertThrows(StalePlan::class.java) {
                db.saveCookProgress(state.copy(session = null), original.copy(mealId = meal.id))
            }
            db.removeRecipe(recipe.id)
            assertThrows(StalePlan::class.java) { db.saveCookProgress(state.copy(session = null), original) }
            assertNull(db.cookSession())
        }
    }

    @Test fun deletingThePlanBlocksUnplannedDeductionAndUndoKeepsTimers() {
        val rice = Food(name = "Rice", quantity = 300.toBigDecimal(), unit = "g")
        val recipe = Recipe(title = "Rice bowl", ingredients = listOf(Ingredient("Rice", 100.0, "g")))
        val meal = PlannedMeal(recipe.id, LocalDate.now())
        val progress = CookSession(recipe.id, 1.0, mealId = meal.id, showing = false, timers = listOf(CookTimer("Rest", 300)))
        KitchenStore(context).use { db ->
            db.save(rice)
            db.saveRecipe(recipe)
            db.saveMeal(meal)
            db.updateSession(progress)
            db.deleteMeal(meal)
            assertEquals(progress, db.cookSession())
            val preview = planner.plan(recipe.ingredients, db.items())
            assertThrows(StalePlan::class.java) { db.applyPlan(recipe, 1.0, preview, true, false, placement) }
            assertEquals(rice, db.items().single())
            db.deletions.undo(db, db.deletions.latest!!)
            assertEquals(meal, db.meals().single())
            assertEquals(progress, db.cookSession())
            val restored = progress.copy(showing = true)
            db.updateSession(restored)
            db.applyPlan(recipe, 1.0, preview, true, true, placement, true, CookReview("local", restored, meal))
            assertEquals("200 g", db.items().single().amount)
            assertEquals(progress.timers, db.cookSession()?.timers)
        }
    }

    @Test fun staleAndFailedCooksCannotPartiallyDeductOrMarkCooked() {
        KitchenStore(context).use { store ->
            val rice = Food(name = "Rice", unit = "cup")
            val recipe = Recipe(title = "Rice bowl", ingredients = listOf(Ingredient("Rice", 1.0, "cup"),
                Ingredient("Eggs", 2.0, "each")))
            store.saveRecipe(recipe)
            store.save(rice)
            val preview = planner.plan(recipe.ingredients, store.items())
            fun cook() = store.applyPlan(recipe, 1.0, preview, true, true, placement)
            store.save(rice.copy(quantity = 2.toBigDecimal()))
            assertThrows(StalePlan::class.java) { cook() }
            assertEquals("2 cup", store.items().single().amount)
            store.save(rice)
            store.writableDatabase.execSQL("""CREATE TRIGGER fail_list BEFORE INSERT ON food
                WHEN NEW.shopping = 1 BEGIN SELECT RAISE(ABORT, 'Simulated failure'); END""")
            assertThrows(SQLException::class.java) { cook() }
            assertEquals(rice, store.items().single())
            assertEquals(recipe, store.recipes().single())
            store.writableDatabase.execSQL("DROP TRIGGER fail_list")
            assertEquals(1, cook())
            assertTrue(store.items().single().shopping)
            assertNotNull(store.recipes().single().lastCookedAt)
            assertThrows(StalePlan::class.java) { cook() }
        }
    }

    @Test fun progressSurvivesReopenButEndsOnDeleteCompletionOrTimeout() {
        val recipe = Recipe(title = "Eggs", ingredients = listOf(Ingredient("Egg", 1.0, "each")))
        val progress = CookSession(recipe.id, 1.5, 1, setOf(recipe.ingredients.single().id), showing = false)
        KitchenStore(context).use { store ->
            store.saveRecipe(recipe)
            store.updateSession(progress.copy(gathered = emptySet()))
            assertNull(store.cookSession())
            store.updateSession(progress)
            store.saveRecipe(recipe.copy(favorited = true))
        }
        KitchenStore(context).use { store ->
            assertEquals(progress, store.cookSession())
            assertNull(store.cookSession(progress.touchedAt + 43_200_001L))
            store.removeRecipe(recipe.id)
            assertNull(store.cookSession())
            store.saveRecipe(recipe)
            store.updateSession(progress)
            val plan = planner.plan(recipe.ingredients, emptyList(), 1.5)
            store.applyPlan(recipe, 1.5, plan, true, false, placement)
            assertNull(store.cookSession())
        }
    }
}
