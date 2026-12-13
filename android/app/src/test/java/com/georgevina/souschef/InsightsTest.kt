package com.georgevina.souschef

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class InsightsTest {
    private val now = ZonedDateTime.parse("2026-10-21T12:00:00-04:00[America/New_York]")
    private val today = now.toLocalDate()
    private fun day(days: Long) = now.plusDays(days).toInstant().toEpochMilli()
    private fun plan(missing: Int, checks: List<String> = emptyList()) =
        CookingPlan(List(missing) { Ingredient("Ingredient $it") }, checks, emptyList(), 0)

    @Test fun useItUpRanksDistinctFoodThenSoonestDateThenReadinessLikeIos() {
        fun recipe(title: String, vararg names: String) = Recipe(title = title,
            ingredients = names.map { Ingredient(it) })
        val plain = recipe("Plain pasta", "Pasta")
        val pasta = recipe("Spinach pasta", "Pasta", "Spinach")
        val creamed = recipe("Creamed spinach", "Spinach", "Milk")
        val soup = recipe("Spinach soup", "Spinach", "Stock")
        val pudding = recipe("Milk pudding", "Milk")
        val recipes = listOf(plain, pasta, creamed, soup, pudding)
        val state = KitchenState(items = listOf(Food(name = "Milk", expires = today.plusDays(2)),
            Food(name = "Spinach", expires = today.plusDays(1)), Food(name = "Pasta")),
            recipes = recipes, plans = recipes.associate { it.id to plan(if (it == soup) 1 else 0) })
        val rows = state.rankedRecipes(today, 3).rankForUsingUp()
        assertEquals(listOf(creamed, pasta, soup, pudding), rows.map { it.recipe })
        assertEquals("Uses Spinach (tomorrow), Milk (in 2 days)", rows.first().expirySummary(today))
        assertEquals(listOf(creamed, pasta, soup), state.rankedRecipes(today, 1).rankForUsingUp().map { it.recipe })
        assertTrue(state.rankedRecipes(today, 0).rankForUsingUp().isEmpty())
    }

    @Test fun repeatedIngredientsKeepDistinctLotsAndShowThreeDates() {
        val recipe = Recipe(title = "Milk bread", ingredients = listOf(Ingredient("Milk"),
            Ingredient("Cream", mappingLabel = "Milk")))
        val lots = listOf(0L, -1L, 2L, -3L).map { Food(name = "Milk", expires = today.plusDays(it)) }
        val state = KitchenState(items = lots, recipes = listOf(recipe), plans = mapOf(recipe.id to plan(0)))
        val row = state.rankedRecipes(today, 3).rankForUsingUp().single()
        assertEquals(4, row.soon.size)
        assertEquals("Uses Milk (expired 3 days ago), Milk (expired yesterday), Milk (today)…", row.expirySummary(today))
    }

    @Test fun popularityAndTagsMatchTheIOSMealPlannerFixture() {
        val curry = Recipe(title = "Curry", createdAt = day(-90), lastCookedAt = day(-2), totalTimeMinutes = 30,
            ingredients = listOf(Ingredient("Cream", mappingLabel = "Milk")), tags = listOf("dinner"))
        val roast = Recipe(title = "Roast", createdAt = day(-10), lastCookedAt = day(-1), totalTimeMinutes = 90,
            ingredients = listOf(Ingredient("Potatoes")), tags = listOf("dinner"))
        val salad = Recipe(title = "Salad", createdAt = day(-3), totalTimeMinutes = 10,
            ingredients = listOf(Ingredient("Onions")), tags = listOf("lunch", "dinner", "lunch"))
        val old = Recipe(title = "Note", createdAt = day(-200), lastCookedAt = day(-100))
        fun meal(recipe: Recipe, days: Long) = PlannedMeal(recipe.id, today.plusDays(days))
        val state = KitchenState(recipes = listOf(salad, roast, curry, old),
            plans = mapOf(curry.id to plan(0), roast.id to plan(1), salad.id to plan(3), old.id to plan(0)),
            meals = listOf(meal(roast,-1), meal(roast,2), meal(salad,1), meal(curry,-50), meal(salad,15)),
            items = listOf(Food(name = "Milk", expires = today.plusDays(3))))
        val stats = RecipeStats(state, today, 3, RecipePeriod.Month, now)
        assertEquals(listOf(roast to 2, salad to 1, curry to 1), stats.popular)
        assertEquals(listOf(salad, roast), stats.recent)
        assertEquals(setOf(curry.id), stats.ready)
        assertEquals(setOf(roast.id), stats.almost)
        assertEquals(setOf(salad.id), stats.quick)
        assertEquals(setOf(curry.id), stats.expiring)
        assertEquals(listOf("dinner" to 3, "lunch" to 1), stats.tags)
        assertEquals(listOf(roast, salad, curry), stats.visible("dinner", "popular"))
        assertEquals(listOf(salad), stats.visible("onions","tag:lunch"))
        assertEquals(emptySet<String>(), RecipeStats(state, today, 2, RecipePeriod.Week, now).expiring)
    }

    @Test fun librarySearchFoldsNamesTagsAndIngredientsWithoutChangingFavoritesOrRank() {
        val cream = Recipe(title = "Crème brûlée", tags = listOf("Sucré"), favorited = true,
            ingredients = listOf(Ingredient("Café", mappingLabel = "Coffee")))
        val other = Recipe(title = "Café au lait", tags = listOf("Brunch"))
        val state = KitchenState(recipes = listOf(cream, other), plans = mapOf(cream.id to plan(1)), meals = listOf(
            PlannedMeal(cream.id, today), PlannedMeal(other.id, today), PlannedMeal(other.id, today.plusDays(1))))
        val stats = RecipeStats(state, today, 3, RecipePeriod.Month, now)
        assertEquals(listOf(cream), stats.visible("  CREME BRULEE ", ""))
        assertEquals(listOf(cream), stats.visible("sucre", "favorite"))
        assertEquals(listOf(other, cream), stats.visible("cafe", "popular"))
        assertEquals(listOf(cream), stats.visible("cafe\u0301", "tag:Sucré"))
        assertEquals(listOf(other), stats.visible("CafÉ", "tag:Brunch"))
        assertTrue(stats.visible("Coffee", "").isEmpty())
        assertTrue(cream.matches("cafe"))
        assertFalse(cream.matches("coffee"))
    }

    @Test fun periodsUseCalendarDaysAcrossDSTAndIncludeOnlySixFutureDays() {
        val clock = ZonedDateTime.parse("2026-03-11T12:00:00-04:00[America/New_York]")
        val date = clock.toLocalDate()
        val edge = clock.minusDays(30).toInstant().toEpochMilli()
        val a = Recipe(title = "At cutoff", createdAt = edge, lastCookedAt = clock.minusDays(7).toInstant().toEpochMilli())
        val b = Recipe(title = "Earlier", createdAt = edge - 1, lastCookedAt = a.lastCookedAt!! - 1)
        val state = KitchenState(recipes = listOf(a, b), meals = listOf(
            PlannedMeal(a.id, date.minusDays(8)), PlannedMeal(a.id, date.minusDays(30)),
            PlannedMeal(b.id, date.minusDays(31)), PlannedMeal(b.id, date.plusDays(6)),
            PlannedMeal(b.id, date.plusDays(7)), PlannedMeal(newId(), date)))
        val week = RecipeStats(state, date, 3, RecipePeriod.Week, clock)
        val month = RecipeStats(state, date, 3, RecipePeriod.Month, clock)
        assertEquals(listOf(a), week.recent)
        assertEquals(listOf(a to 1, b to 1), week.popular)
        assertEquals(listOf(a to 3, b to 2), month.popular)
    }

    @Test fun freshnessUsesOnlyDatedStockAndTallyUsesOnlyThisMonth() {
        fun item(name: String, days: Long) = Food(name = name, expires = today.plusDays(days))
        val state = KitchenState(items = listOf(item("Milk",1), item("Yogurt",10), item("Cheese",20),
            item("Cream",-2), Food(name = "Rice"), item("Gone",30).copy(quantity = java.math.BigDecimal.ZERO),
            item("Cart",0).copy(shopping = true)), outcomes = listOf(
            PantryOutcome("Rice", false, today, null), PantryOutcome("Milk", true, today, today),
            PantryOutcome("Peas", false, today.withDayOfMonth(1), null),
            PantryOutcome("Cream", true, today.minusMonths(1), null)))
        val stats = PantryStats(state, today, 3)
        assertEquals(5, stats.total)
        assertEquals(50, stats.freshPercent)
        assertEquals(1, stats.past)
        assertEquals(1, stats.soon)
        assertEquals(1, stats.undated)
        assertEquals(listOf("Cream", "Milk"), stats.expiring.map { it.name })
        assertEquals(67, stats.month.usedPercent)
        assertNull(PantryStats(KitchenState(items = listOf(Food(name = "Rice"))), today, 3).freshPercent)
    }

    @Test fun categoriesRollUpAtSixAndReadinessSeparatesMissingFromQuantityChecks() {
        val bulk = (categories.take(6) + "Produce").map { Food(name = it, category = it) }
        val recipe = Recipe(title = "Chowder", totalTimeMinutes = 20, ingredients = listOf(Ingredient("Milk")))
        val state = KitchenState(items = bulk, recipes = listOf(recipe), plans = mapOf(recipe.id to plan(0, listOf("Milk"))))
        val stats = PantryStats(state, today, 3)
        assertEquals("Produce" to 2, stats.categories.first())
        assertEquals("Everything else" to 2, stats.categories.last())
        assertEquals(5, stats.categories.size)
        assertEquals(1, stats.ready)
        assertEquals(1, stats.readyWithChecks)
        val book = RecipeStats(state, today, 3, RecipePeriod.Month, now)
        assertEquals(1, book.readyWithChecks)
        assertEquals(listOf(recipe), book.visible("", "quick"))
        assertEquals(listOf(recipe), book.visible("", "ready"))
        assertFalse(state.plans.getValue(recipe.id).ready)
    }
}
