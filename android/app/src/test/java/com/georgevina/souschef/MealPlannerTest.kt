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
class MealPlannerTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val placement by lazy { Placement(context.assets) }
    private val date = LocalDate.parse("2030-02-28")
    private val recipe = Recipe(title = "Porridge", servings = 2, ingredients = listOf(Ingredient("Milk", 500.0, "ml")))
    private val dinner = PlannedMeal(recipe.id, date, servings = 4, note = "Double batch")
    private val breakfast = dinner.copy(id = newId(), slot = MealSlot.Breakfast, servings = 2)

    @Test fun scaledMealsShareStockAcrossDaysAndIgnoreCookedAndOtherWeeks() {
        val stock = listOf(Food(name = "Milk", unit = "L"))
        val meals = listOf(dinner, breakfast, dinner.copy(day = date.plusDays(6)),
            dinner.copy(day = date.plusDays(7)), dinner.copy(cookedAt = 123))
        KitchenStore(context).use { store ->
            val result = MealPlanner.shortages(date, meals, listOf(recipe), stock, store.planner)
            assertEquals(3, result.count)
            assertEquals(1500.0, result.missing.single().quantity!!, 0.001)
            assertEquals("ml", result.missing.single().unit)
            assertEquals(dinner, MealPlanner.tonight(meals, date.atTime(8, 0)))
            assertEquals(breakfast, MealPlanner.tonight(listOf(breakfast), date.atTime(20, 0)))
            assertNull(MealPlanner.tonight(meals, date.minusDays(1).atTime(18, 0)))
        }
    }

    @Test fun checkOffAndIncompatibleNotesRemainIntactWhenRepeatingTheMerge() {
        val needs = MealPlanner.combine(listOf(Ingredient("Milk", 250.0, "ml"), Ingredient("Milk", 1.0, "L"),
            Ingredient("Carrots", 2.0, "each"), Ingredient("carrot"), Ingredient("Oats", 1.0, "cup")))
        assertEquals(1250.0, needs.first().quantity!!, 0.001)
        val bought = Food(name = "milk", shopping = true, checked = true, unit = "L")
        val carrots = Food(name = "Carrot", unit = "kg", shopping = true, note = "Organic")
        val gap = MealPlanner.gap(needs, listOf(bought, carrots), placement)
        assertEquals("250 ml", gap.changes.single { it.name == "Milk" }.amount)
        assertEquals("Organic; plus 2 for planned meals", gap.changes.single { it.id == carrots.id }.note)
        assertEquals(3, gap.changes.size)
        val next = MealPlanner.gap(needs, listOf(bought) + gap.changes, placement)
        assertTrue(next.changes.isEmpty())
        assertEquals(3, next.covered)
    }

    @Test fun cookPlannedPortionsAndOnlyMarkTheChosenMeal() {
        KitchenStore(context).use { store ->
            store.saveRecipe(recipe)
            store.saveMeal(dinner)
            store.saveMeal(breakfast)
            store.save(Food(name = "Milk", unit = "ml", quantity = 1200.toBigDecimal()))
            assertEquals(1, store.addWeek(date, placement))
            assertEquals(0, store.addWeek(date, placement))
            store.updateSession(CookSession(recipe.id, dinner.scale(recipe), mealId = dinner.id))
        }
        KitchenStore(context).use { store ->
            assertEquals(listOf(breakfast, dinner), store.meals())
            assertEquals("300 ml", store.items().single { it.shopping }.amount)
            val session = requireNotNull(store.cookSession())
            val preview = store.planner.plan(recipe.ingredients, store.items(), session.scale)
            store.applyPlan(recipe, session.scale, preview, true, true, placement)
            assertEquals("200 ml", store.items().single { !it.shopping }.amount)
            assertNull(store.meals().first().cookedAt)
            assertNotNull(store.meals().last().cookedAt)
            assertNull(store.cookSession())
            assertEquals(0, store.addWeek(date, placement))
        }
    }

    @Test fun cookingBeforePuttingAwayDoesNotDuplicateTheWeeklyShoppingList() {
        KitchenStore(context).use { store ->
            store.saveRecipe(recipe)
            store.saveMeal(dinner)
            assertEquals(1, store.addWeek(date, placement))
            val before = store.items()
            val scale = dinner.scale(recipe)
            store.updateSession(CookSession(recipe.id, scale, mealId = dinner.id))
            val plan = store.planner.plan(recipe.ingredients, before, scale)
            assertEquals(0, store.applyPlan(recipe, scale, plan, true, true, placement))
            assertEquals(before, store.items())
        }
    }
}
