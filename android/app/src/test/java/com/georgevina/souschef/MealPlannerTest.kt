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

    @Test fun dropUsesLatestMealAndUpdatesOnlyCloudScheduleFields() {
        val lunch = PlanTarget(date, MealSlot.Lunch)
        val target = PlanTarget(date.plusDays(2), MealSlot.Dinner)
        val id = KitchenStore(context).use { store ->
            store.saveRecipe(recipe)
            val initial = requireNotNull(store.dropPlan(PlanSource.Recipe(recipe.id), lunch))
            assertEquals(recipe.servings, initial.servings)
            val source = PlanSource.Meal(initial.id)
            val edited = initial.copy(servings = 4, note = "Reserved", cookedAt = 42, updatedAt = 123)
            store.saveMeal(edited)
            assertNull(store.dropPlan(source, lunch))
            assertEquals(edited, store.meals().single())
            val moved = requireNotNull(store.dropPlan(source, target))
            assertEquals(edited.copy(day = target.day, slot = target.slot, updatedAt = moved.updatedAt), moved)
            val op = CloudMerge.changes(mapOf(initial.id to CloudRecords.meal(edited)),
                mapOf(initial.id to CloudRecords.meal(moved))).single()
            assertEquals("update", op.kind)
            assertEquals(setOf("day", "slotRaw", "updatedAt"), op.keys)
            assertEquals(moved, CloudRecords.toMeal(op.record))
            moved.id
        }
        KitchenStore(context).use { store ->
            val moved = store.meals().single()
            assertEquals(id, moved.id)
            assertEquals(42L, moved.cookedAt)
            assertEquals(target.day, moved.day)
            store.deleteMeal(moved)
            assertNull(store.dropPlan(PlanSource.Meal(id), lunch))
            assertNull(store.dropPlan(PlanSource.Recipe(newId()), lunch))
            assertTrue(store.meals().isEmpty())
        }
    }

    @Test fun stackedMealsCountOnceButAllOpenMealsNeedGroceriesAndSessionsFollowMoves() {
        val target = PlanTarget(date, MealSlot.Lunch)
        KitchenStore(context).use { store ->
            store.saveRecipe(recipe)
            store.saveMeal(dinner)
            store.updateSession(CookSession(recipe.id, dinner.scale(recipe), mealId = dinner.id))
            store.dropPlan(PlanSource.Recipe(recipe.id), target)
            store.dropPlan(PlanSource.Recipe(recipe.id), PlanTarget(date, MealSlot.Snack))
            store.dropPlan(PlanSource.Meal(dinner.id), target)
            val state = KitchenState(recipes = store.recipes(), meals = store.meals())
            val needs = MealPlanner.shortages(date, state.meals, state.recipes, emptyList(), store.planner)
            val week = PlanWeek(date, needs, MealPlanner.gap(needs.missing, emptyList(), placement), state)
            assertEquals(1, week.filled)
            assertEquals(2, week.slots.getValue(target).size)
            assertEquals(3, week.open)
            assertEquals(2000.0, needs.missing.single().quantity!!, 0.001)
            store.dropPlan(PlanSource.Meal(dinner.id), target.copy(day = date.plusWeeks(1)))
            assertEquals(1, store.addWeek(date, placement))
            assertEquals(0, store.addWeek(date, placement))
            assertEquals("1000 ml", store.items().single().amount)
        }
        KitchenStore(context).use { store ->
            assertEquals(dinner.id, store.cookSession()?.mealId)
            assertEquals(2.0, store.cookSession()?.scale)
            assertEquals(date.plusWeeks(1), store.meals().single { it.id == dinner.id }.day)
        }
    }

    @Test fun pickerPrioritizesFavoritesAndSearchesTitles() {
        val a = Recipe(title = "Apple")
        val b = Recipe(title = "Banana")
        val c = Recipe(title = "Pear", favorited = true)
        val recipes = listOf(b, c, a)
        assertEquals(listOf(c, a, b), recipes.plannerChoices(""))
        assertEquals(listOf(c, a), recipes.plannerChoices(" P "))
    }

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
