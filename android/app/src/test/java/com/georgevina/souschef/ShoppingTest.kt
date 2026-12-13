package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShoppingTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun matchesTheIosAisleExamples() {
        val reference = File("../../ios/SousChefTests/AisleGuessTests.swift").readText()
        val examples = Regex("""\("([^"]+)", "([^"]+)"\)""").findAll(reference).toList()
        assertTrue(examples.size >= 120)
        for ((name, aisle) in examples.map { it.destructured }) {
            assertEquals(name, aisle, Aisles.guess(name))
            assertTrue(aisle in categories)
        }
        val unknown = reference.substringBefore("func hasNoOpinionOnNames").substringAfterLast("@Test(arguments: [")
        val names = Regex(""""([^"]*)"""").findAll(unknown).map { it.groupValues[1] }.toList()
        assertTrue(names.size >= 11)
        for (name in names) assertNull(name, Aisles.guess(name))
        assertEquals("Spices & Seasonings", Aisles.guess("Nutmeg"))
        assertEquals("Produce", Aisles.guess("Butternut squash"))
        assertEquals("Frozen", Aisles.guess("Frozen canned peas"))
    }

    @Test fun quickAddAndShareOnlyOpenGroceriesInCreationOrder() {
        val rules = Placement(app.assets)
        val milk = shoppingEntry(" 2 L milk ", rules).copy(createdAt = 1)
        val kale = shoppingEntry("Kale", rules).copy(createdAt = 2)
        val onions = shoppingEntry("1½ cups onions, diced", rules).copy(createdAt = 3)
        assertEquals("diced", onions.note)
        assertEquals("1.5 cups", onions.amount)
        assertTrue(kale.unspecified)
        assertEquals("", kale.amount)
        assertEquals(Place.Fridge, milk.place)
        val soap = shoppingEntry("Soap", rules).copy(createdAt = 4, checked = true)
        val list = ShoppingList(listOf(soap, kale, Food(name = "private pantry"), onions, milk))
        assertEquals(listOf("Produce", "Dairy"), list.aisles.keys.toList())
        assertEquals(listOf(kale, onions), list.aisles["Produce"])
        assertEquals(listOf(soap), list.cart)
        assertEquals("Shopping list\n☐ 2 l milk\n☐ Kale\n☐ 1½ cups onions", list.share())
        val lemons = Food(name = "Lemons", shopping = true, quantity = 3.toBigDecimal())
        assertEquals("3", lemons.shoppingAmount)
        assertEquals("3 each", lemons.amount)
        assertEquals("Shopping list\n☐ 3 Lemons", ShoppingList(listOf(lemons)).share())
    }

    @Test fun shoppingProjectionUsesTheCartOnceAndTreatsMissingQuantitiesAsOne() {
        val planner = CookingPlanner(IngredientMatch(app.assets))
        val milk = Food(name = "Milk", quantity = 100.toBigDecimal(), unit = "ml")
        val cart = milk.copy(id = newId(), shopping = true, checked = true, unit = "l", quantity = "0.4".toBigDecimal())
        val lemon = Food(name = "Lemon", shopping = true, unit = "", unspecified = true,
            quantity = 7.toBigDecimal(), expires = java.time.LocalDate.now())
        val items = listOf(milk, cart, lemon)
        val one = Recipe(title = "Lemon wedges", ingredients = listOf(Ingredient("Lemon", 1.0, "each")))
        val two = Recipe(title = "Lemonade", ingredients = listOf(Ingredient("Lemon", 2.0, "each")))
        val check = Recipe(title = "Pie", ingredients = listOf(Ingredient("Lemon", 100.0, "g")))
        val five = Recipe(title = "Cold milk", ingredients = listOf(Ingredient("Milk", 500.0, "ml")))
        val six = Recipe(title = "More milk", ingredients = listOf(Ingredient("Milk", 600.0, "ml")))
        val ready = Recipe(title = "Already ready", ingredients = listOf(Ingredient("Milk", 10.0, "ml")))
        val recipes = listOf(one, two, five, six, ready, check, Recipe(title = "No ingredients"))
        val state = KitchenState(items = items, recipes = recipes,
            plans = recipes.associate { it.id to planner.plan(it.ingredients, items) })
        val matches = state.unlockedByShopping { recipe, projected ->
            assertEquals(3, projected.size)
            assertTrue(projected.none { it.shopping || it.checked })
            assertEquals(milk, projected.first())
            assertNull(projected.last().expires)
            planner.plan(recipe.ingredients, projected)
        }
        assertEquals(listOf(ShoppingUnlock(five, false), ShoppingUnlock(one, false), ShoppingUnlock(check, true)), matches)
        assertTrue(state.items.last().unspecified)
        assertEquals(7, state.items.last().quantity.toInt())
        assertTrue(state.items[1].checked)
    }

    @Test fun batchDeletionAndUndoRejectStaleChangesAtomically() {
        KitchenStore(app).use { db ->
            val pantry = Food(name = "Keep")
            val one = Food(name = "Rice", checked = true, shopping = true)
            val two = Food(name = "Eggs", shopping = true, recipeId = newId())
            val rows = listOf(one, two)
            (rows + pantry).forEach(db::save)
            assertThrows(SQLException::class.java) { db.changeGroceries(listOf(one, two.copy(name = "wrong")), false) }
            assertEquals((rows + pantry).toSet(), db.items().toSet())
            db.changeGroceries(rows, false)
            assertEquals(listOf(pantry), db.items())
            db.save(two.copy(name = "changed"))
            assertThrows(SQLException::class.java) { db.changeGroceries(rows, true) }
            assertTrue(db.items().none { it.id == one.id })
            db.remove(two)
            db.changeGroceries(rows, true)
            assertEquals((rows + pantry).toSet(), db.items().toSet())
            assertThrows(IllegalArgumentException::class.java) { db.changeGroceries(listOf(pantry), false) }
        }
    }
}
