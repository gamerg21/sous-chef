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
