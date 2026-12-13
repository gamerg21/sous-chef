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
            assertEquals(WeekShopResult(1, 0), store.addWeek(date, placement))
            assertEquals(WeekShopResult(0, 0), store.addWeek(date, placement))
            assertEquals("1000 ml", store.items().single().amount)
        }
        KitchenStore(context).use { store ->
            assertEquals(dinner.id, store.cookSession()?.mealId)
            assertEquals(2.0, store.cookSession()?.scale)
            assertEquals(date.plusWeeks(1), store.meals().single { it.id == dinner.id }.day)
        }
    }

    @Test fun weekReceiptMatchesIOSShoppingFixturesAndPersistsAcrossReopen() {
        val dish = Recipe(title = "Pancakes", ingredients = listOf(Ingredient("Carrot", 1.0),
            Ingredient("Milk", 1.0, "l"), Ingredient("Flour", 200.0, "g"), Ingredient("Salt"), Ingredient("Eggs", 6.0)))
        val carrots = Food(name = "Carrots", quantity = 500.toBigDecimal(), unit = "g", shopping = true, note = "Small ones")
        val milk = Food(name = "milk", quantity = 500.toBigDecimal(), unit = "ml", shopping = true, checked = true)
        val flour = Food(name = "Flour", shopping = true, unspecified = true)
        val salt = Food(name = "salt", shopping = true, checked = true, unspecified = true)
        val eggs = Food(name = "Egg", unit = "", quantity = 12.toBigDecimal(), shopping = true)
        KitchenStore(context).use { store ->
            store.saveRecipe(dish)
            store.saveMeal(PlannedMeal(dish.id, date))
            listOf(carrots, milk, flour, salt, eggs).forEach(store::save)
            val needs = MealPlanner.shortages(date, store.meals(), store.recipes(), store.items(), store.planner)
            val preview = MealPlanner.gap(needs.missing, store.items(), placement)
            assertEquals(5, preview.needs)
            assertEquals(2, preview.covered)
            assertEquals(3, preview.remaining)
            assertEquals(WeekShopResult(1, 2), preview.result)
            assertEquals(preview.result, store.addWeek(date, placement))
        }
        KitchenStore(context).use { store ->
            val items = store.items().associateBy { it.id }
            assertEquals(6, items.size)
            assertEquals(milk, items[milk.id])
            assertEquals(salt, items[salt.id])
            assertEquals(eggs, items[eggs.id])
            assertEquals("Small ones; plus 1 for planned meals", items[carrots.id]!!.note)
            assertEquals("200 g", items[flour.id]!!.amount)
            assertEquals("0.5 l", items.values.single { it.source == "meal-plan" }.amount)
            assertEquals(WeekShopResult(0, 0), store.addWeek(date, placement))
            assertEquals(items, store.items().associateBy { it.id })
        }
    }

    @Test fun noteMergesAndUnitConversionsCountChangedRowsOnlyOnce() {
        val carrots = Food(name = "Carrots", quantity = 500.toBigDecimal(), unit = "g", shopping = true,
            note = "Organic; plus 1 for planned meals")
        val needs = listOf(Ingredient("Carrot", 2.0), Ingredient("carrots", 1.0, "cup"))
        val gap = MealPlanner.gap(needs, listOf(carrots), placement)
        assertEquals(2, gap.remaining)
        assertEquals(WeekShopResult(0, 1), gap.result)
        assertEquals("Organic; plus 2 and 1 cup for planned meals", gap.changes.single().note)
        assertEquals(0, MealPlanner.gap(needs, gap.changes, placement).remaining)
        val empty = MealPlanner.gap(needs, emptyList(), placement)
        assertEquals(WeekShopResult(1, 0), empty.result)
        assertEquals("plus 1 cup for planned meals", empty.changes.single().note)
        val newMilk = Food(name = "Milk", unit = "l", shopping = true, createdAt = 100)
        val oldMilk = newMilk.copy(id = newId(), createdAt = 1)
        val milk = listOf(Ingredient("Milk", 3.0, "l"))
        val result = MealPlanner.gap(milk, listOf(newMilk, oldMilk), placement)
        assertEquals(result, MealPlanner.gap(milk, listOf(oldMilk, newMilk), placement))
        assertEquals(oldMilk.copy(quantity = 2.toBigDecimal()), result.changes.single())
    }

    @Test fun conversionRemainderDoesNotKeepOfferingAnIdenticalTopUp() {
        val rows = listOf(Food(name = "Milk", unit = "cup", shopping = true))
        val missing = listOf(Ingredient("Milk", 400.0, "ml"))
        val first = MealPlanner.gap(missing, rows, placement)
        assertEquals(WeekShopResult(0, 1), first.result)
        assertEquals("1.6907 cup", first.changes.single().amount)
        val again = MealPlanner.gap(missing, first.changes, placement)
        assertEquals(0, again.remaining)
        assertTrue(again.changes.isEmpty())
        val precise = rows.single().copy(quantity = "1.690701".toBigDecimal())
        assertTrue(MealPlanner.gap(missing, listOf(precise), placement).changes.isEmpty())
    }

    @Test fun receiptWordingDistinguishesNewRowsFromTopUps() {
        assertEquals("Your list already covers this week", WeekShopResult(0, 0).message)
        assertEquals("Added 1 item to your list", WeekShopResult(1, 0).message)
        assertEquals("Added 5 items to your list", WeekShopResult(5, 0).message)
        assertEquals("Topped up 1 item on your list", WeekShopResult(0, 1).message)
        assertEquals("Topped up 2 items on your list", WeekShopResult(0, 2).message)
        assertEquals("Added 1 and topped up 1 on your list", WeekShopResult(1, 1).message)
        assertEquals("Added 3 and topped up 2 on your list", WeekShopResult(3, 2).message)
    }

    @Test fun pickerPrioritizesFavoritesAndSearchesTitles() {
        val a = Recipe(title = "Apple")
        val b = Recipe(title = "Banana")
        val c = Recipe(title = "Pear", favorited = true)
        val recipes = listOf(b, c, a)
        assertEquals(listOf(c, a, b), recipes.plannerChoices(""))
        assertEquals(listOf(c, a), recipes.plannerChoices(" P "))
        val flan = Recipe(title = "Crème brûlée")
        assertEquals(listOf(flan), (recipes + flan).plannerChoices(" CREME BRU "))
        assertEquals(1.0, dinner.copy(servings = 0).scale(recipe), 0.0)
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
            assertEquals(WeekShopResult(1, 0), store.addWeek(date, placement))
            assertEquals(WeekShopResult(0, 0), store.addWeek(date, placement))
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
            assertEquals(WeekShopResult(0, 0), store.addWeek(date, placement))
        }
    }

    @Test fun cookingBeforePuttingAwayDoesNotDuplicateTheWeeklyShoppingList() {
        KitchenStore(context).use { store ->
            store.saveRecipe(recipe)
            store.saveMeal(dinner)
            assertEquals(WeekShopResult(1, 0), store.addWeek(date, placement))
            val before = store.items()
            val scale = dinner.scale(recipe)
            store.updateSession(CookSession(recipe.id, scale, mealId = dinner.id))
            val plan = store.planner.plan(recipe.ingredients, before, scale)
            assertEquals(0, store.applyPlan(recipe, scale, plan, true, true, placement))
            assertEquals(before, store.items())
        }
    }
}
