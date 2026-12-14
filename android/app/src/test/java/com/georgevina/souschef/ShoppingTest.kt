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

    @Test fun quickEntryMatchesSwiftIngredientParserAndPreservesUnmeasuredRequests() {
        val rules = Placement(app.assets)
        // Input, name, quantity, unit and note from Domain/RecipeParsing.swift.
        val examples = """
            2 cups flour, sifted|flour|2.0|cups|sifted
            1 1/2 tsp salt|salt|1.5|tsp|
            ½ cup milk|milk|0.5|cup|
            200g spaghetti|spaghetti|200.0|g|
            3 large eggs|eggs|3.0|each|large
            1 (14 oz) can tomatoes|tomatoes|1.0|can|14 oz
            2-3 cloves garlic|garlic|||2–3 cloves
            Salt and pepper, to taste|Salt and pepper|||to taste
            For garnish: 2 tbsp parsley, finely chopped (optional)|parsley|2.0|tbsp|for garnish; optional; finely chopped
            2 (14 oz) cans of **black beans** (low sodium)|black beans|2.0|cans|14 oz; low sodium
            To serve: 3 (small) bags (12 oz) OF **large apples**, peeled (organic)|apples|3.0|bags|to serve; large; small; 12 oz; organic; peeled
            2 cans|2 cans|||
            2 (14 oz) cans (drained)|2 (14 oz) cans (drained)|||
            For serving: Salt and pepper, to taste (optional)|Salt and pepper|||for serving; to taste; optional
            2–3 tbsp large chili flakes (optional)|chili flakes|||2–3 tbsp; large; optional
            Formula 2 (unsweetened)|Formula 2 (unsweetened)|||
            Vitamin B12, chopped|Vitamin B12, chopped|||
            1½ fl.   oz.   lime juice|lime juice|1.5|fl. oz|
            2 cups of|2 cups of|||
            [ ]   2    large   red   onions|red onions|2.0|each|large
            2 cans of (15 oz) beans, drained|beans|2.0|cans|15 oz; drained
            1 box () pasta*|pasta|1.0|box|
            1 (small) (fresh) (local) (organic) (raw) (premium) pears|(raw) (premium) pears|1.0|each|small; fresh; local; organic
        """.trimIndent()
        for (line in examples.lines()) {
            val (input, name, amount, unit, note) = line.split('|')
            val ingredient = IngredientParser.parse(input)
            assertEquals(input, listOf(name, amount, unit, note),
                listOf(ingredient.name, ingredient.quantity?.toString().orEmpty(), ingredient.unit, ingredient.note))
            val row = shoppingEntry(input, rules)
            assertEquals(input, amount.isEmpty(), row.unspecified)
            assertEquals(input, if (row.unspecified) input else name, row.name)
            assertEquals(input, if (row.unspecified) "" else note, row.note)
            assertEquals(input, unit, row.unit)
            assertEquals(input, amount.toDoubleOrNull() ?: 1.0, row.quantity.toDouble(), 0.0)
        }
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
