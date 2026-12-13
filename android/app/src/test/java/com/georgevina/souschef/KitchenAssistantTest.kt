package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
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
class KitchenAssistantTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val today = LocalDate.of(2026, 1, 10)
    private fun KitchenStore.review(action: KitchenAction, input: String) = requireNotNull(
        KitchenState(items(), selected = household?.database ?: "local", placement = rules)
            .reviewAction(action, input, today))
    private fun key() = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")

    @Test fun cookAndAssistantRankNumberedTitlesNaturallyAfterReadinessAndFavorites() {
        fun dish(title: String) = Recipe(title = title, ingredients = listOf(Ingredient("Rice")))
        val favorite = dish("Rice 11").copy(favorited = true)
        val two = dish("Rice 2")
        val ten = dish("Rice 10")
        val plan = CookingPlan(emptyList(), emptyList(), emptyList(), 1)
        val recipes = listOf(ten, two, favorite)
        val state = KitchenState(recipes = recipes, plans = recipes.associate { it.id to plan })
        val expected = listOf(favorite, two, ten)
        assertEquals(expected, state.rankedRecipes(today, 3).map { it.recipe })
        assertEquals(expected, state.recipeIdeas(today).map { it.recipe })
    }

    @Test fun splitsListsAndSpeaksShortAnswersLikeIos() {
        assertEquals(listOf("milk", "eggs", "bread"), splitSpokenList("milk, eggs and bread"))
        assertEquals(listOf("mac and cheese", "salt and pepper"),
            splitSpokenList("mac and cheese and salt and pepper"))
        assertEquals(listOf("Half and half"), splitSpokenList("Half and half."))
        val foods = listOf("macaroni and cheese", "sweet and sour sauce", "fish and chips", "peanut butter and jelly")
        assertEquals(foods, splitSpokenList("macaroni and cheese\nsweet and sour sauce + fish and chips & peanut butter and jelly!"))
        assertTrue(splitSpokenList("   ; ,, ").isEmpty())
        assertEquals("milk", spokenList(listOf("milk")))
        assertEquals("milk and eggs", spokenList(listOf("milk", "eggs")))
        assertEquals("a, b, and 2 more", spokenList(listOf("a", "b", "c", "d"), 2))
        assertEquals("milk, eggs, and bread", spokenList(listOf("milk", "eggs", "bread")))
        val state = KitchenState(placement = rules)
        assertNull(state.reviewAction(KitchenAction.Add, "eggs,".repeat(101), today))
        assertNull(state.reviewAction(KitchenAction.Add, "a".repeat(4097), today))
        assertNull(state.reviewAction(KitchenAction.Add, "  ", today))
    }

    @Test fun quantitiesOpenDuplicatesAndCheckedRowsFollowShoppingRules() {
        KitchenStore(app).use { db ->
            val first = db.review(KitchenAction.Add, "milk, eggs and 2 loaves of bread")
            assertEquals(listOf("milk", "eggs", "loaves of bread"), first.additions.map { it.name })
            assertEquals(2, first.additions.last().quantity.toInt())
            assertEquals("Dairy", first.additions.first().category)
            assertTrue(db.items().isEmpty())
            db.applyAction(first, rules, today)
            val second = db.review(KitchenAction.Add, "2 L Milk, butter, BUTTER and Half and half")
            assertEquals(listOf("butter", "Half and half"), second.additions.map { it.name })
            assertEquals(listOf("2 L Milk", "BUTTER"), second.skipped)
            db.applyAction(second, rules, today)
            db.applyAction(db.review(KitchenAction.Check, "milk"), rules, today)
            assertEquals(4, ShoppingList(db.items()).open.size)
            assertEquals("milk", ShoppingList(db.items()).cart.single().name)
            assertEquals(1, db.review(KitchenAction.Add, "2 L milk").changes)
        }
    }

    @Test fun ambiguousFoodsLeaveEveryBatchAloneAndExactMatchesWin() {
        val rows = listOf("Whole milk", "Oat milk", "Butter", "Peanut butter", "Butter").map { Food(name = it) }
        assertEquals(emptyList<Food>(), bestMatches("milk", rows))
        assertEquals(emptyList<Food>(), bestMatches("nut", rows))
        assertEquals(listOf(rows[2], rows[4]), bestMatches(" butter ", rows))
        assertEquals(listOf(rows[3]), bestMatches("peanut", rows))
        val ambiguous = KitchenState(items = rows, placement = rules).reviewAction(KitchenAction.Empty, "milk", today)!!
        assertTrue(ambiguous.emptied.isEmpty())
        assertEquals("milk", ambiguous.additions.single().name)
        val check = KitchenState(items = rows.map { it.copy(shopping = true) }, placement = rules)
            .reviewAction(KitchenAction.Check, "butter", today)!!
        assertEquals(2, check.checks.size)
        assertEquals(2, check.changes)
    }

    @Test fun emptyBatchesKeepTheirIdentityAndOnlyCountUseThroughTheirDates() {
        val k = key()
        val milk = Food(name = "Whole milk", note = "Keep", brand = "Fixture", expires = today, place = Place.Fridge)
        val stock = listOf(milk, milk.copy(id = newId(), expires = today.minusDays(1)),
            milk.copy(id = newId(), expires = null), milk.copy(id = newId(), expires = today.plusDays(1)))
        KitchenStore(app, k).use { db ->
            stock.forEach(db::save)
            val review = db.review(KitchenAction.Empty, "milk")
            assertEquals(4, review.emptied.size)
            assertEquals("Whole milk", review.additions.single().name)
            db.applyAction(review, rules, today)
        }
        KitchenStore(app, k).use { db ->
            assertEquals(stock.map { it.copy(quantity = BigDecimal.ZERO, expires = null) }.toSet(),
                db.items().filterNot { it.shopping }.toSet())
            assertEquals(setOf(today, today.plusDays(1)), db.outcomes().map { it.expires }.toSet())
            assertTrue(db.outcomes().none { it.wasted })
            assertEquals(0, db.review(KitchenAction.Empty, "Whole milk").changes)
            assertEquals(7, CloudSync(db, rules).pending())
        }
    }

    @Test fun staleDayWrongKitchenChangedStockAndPartialSqlFailureCannotWrite() {
        val k = key()
        KitchenStore(app, k).use { db ->
            val stock = Food(name = "Basil", expires = today)
            db.save(stock)
            val review = db.review(KitchenAction.Empty, "Basil")
            assertThrows(SQLException::class.java) { db.applyAction(review, rules, today.plusDays(1)) }
            KitchenStore(app, key()).use { other ->
                other.save(stock)
                assertThrows(SQLException::class.java) { other.applyAction(review, rules, today) }
                assertEquals(listOf(stock), other.items())
            }
            db.save(stock.copy(note = "newer"))
            assertThrows(SQLException::class.java) { db.applyAction(review, rules, today) }
            db.writableDatabase.execSQL("""CREATE TRIGGER fail_shopping BEFORE INSERT ON food WHEN NEW.shopping=1
                BEGIN SELECT RAISE(ABORT, 'test'); END""")
            val next = db.review(KitchenAction.Empty, "Basil")
            assertThrows(SQLException::class.java) { db.applyAction(next, rules, today) }
            assertTrue(db.outcomes().isEmpty())
            assertEquals(listOf(stock.copy(note = "newer")), db.items())
        }
    }

    @Test fun reviewedListCanCrossTheFirstHouseholdPage() {
        KitchenStore(app, key()).use { db ->
            repeat(SYNC_BATCH_LIMIT - 1) { db.save(Food(name = "Batch $it")) }
            val review = db.review(KitchenAction.Add, "Milk and toast")
            db.applyAction(review, rules, today)
            assertEquals(SYNC_BATCH_LIMIT + 1, CloudSync(db, rules).pending())
            assertEquals(2, db.items().count { it.shopping })
        }
    }

    @Test fun locationsDatesAndRankedSuggestionsMirrorCookAndIos() {
        KitchenStore(app).use { db ->
            val food = listOf(Food(name = "Pasta", quantity = 500.toBigDecimal(), unit = "g"),
                Food(name = "Spinach", quantity = 200.toBigDecimal(), unit = "g", place = Place.Fridge, expires = today.plusDays(1)),
                Food(name = "Garlic", quantity = 5.toBigDecimal()), Food(name = "Gone", quantity = BigDecimal.ZERO),
                Food(name = "Soap", shopping = true), Food(name = "Cream", expires = today.minusDays(1)))
            val pasta = Ingredient("Pasta", 200.0, "g")
            val recipes = listOf(Recipe(title = "Garlic pasta", favorited = true,
                ingredients = listOf(pasta, Ingredient("Garlic", 2.0, "each"))),
                Recipe(title = "Spinach pasta", ingredients = listOf(pasta, Ingredient("Spinach", 100.0, "g"))),
                Recipe(title = "Pesto pasta", ingredients = listOf(pasta, Ingredient("Basil", 1.0, "bunch"))),
                Recipe(title = "Steak", ingredients = listOf(Ingredient("Steak", 1.0, "each"))))
            val state = KitchenState(food, recipes, recipes.associate { it.id to db.planner.plan(it.ingredients, food) })
            assertEquals(listOf("Cream", "Spinach", "Garlic", "Pasta"), state.onHand().map { it.name })
            assertEquals("Spinach", state.onHand(Place.Fridge).single().name)
            assertEquals(listOf("Cream", "Spinach"), state.items.expiring(today, 1).map { it.name })
            assertEquals(listOf("Spinach pasta", "Garlic pasta", "Pesto pasta"),
                state.recipeIdeas(today).map { it.recipe.title })
            assertEquals("You can make Spinach pasta with what you have. It uses up food that expires soon. Or try Garlic pasta or Pesto pasta.",
                state.recipeIdeas(today).spokenIdeas())
            assertEquals("Pesto pasta is closest. You’re missing Basil.", state.recipeIdeas(today).takeLast(1).spokenIdeas())
        }
    }
}
