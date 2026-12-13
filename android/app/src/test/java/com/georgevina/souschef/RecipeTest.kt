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
class RecipeTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun independentDraftRetainsAttributionAndPhotoButHasItsOwnHistoryAndIds() {
        KitchenStore(context).use { db ->
            val bytes = byteArrayOf(7, 8, 9)
            val original = Recipe(title = "Scones", ingredients = listOf(Ingredient("Cream")),
                steps = listOf(RecipeStep("Knead")), photo = db.photos.stage(bytes), lastCookedAt = 42,
                communityAuthor = "Fixture", sourceURL = "https://example.org/scones", favorited = true)
            db.saveRecipeEdit(null, original)
            db.removeRecipe(original.id)
            assertThrows(StalePlan::class.java) { db.saveRecipeEdit(original, original.copy(title = "Tea")) }
            db.photos.retainDraft(original.photo)
            db.photos.prune(db.items(), db.recipes())
            val copy = original.independentCopy("  Sweet scones ")
            assertNotEquals(original.id, copy.id)
            assertNotEquals(original.ingredients.single().id, copy.ingredients.single().id)
            assertNotEquals(original.steps.single().id, copy.steps.single().id)
            assertEquals(original.communityAuthor, copy.communityAuthor)
            assertEquals(original.sourceURL, copy.sourceURL)
            assertNull(copy.lastCookedAt)
            assertFalse(copy.favorited)
            assertEquals("Sweet scones", copy.title)
            db.saveRecipeEdit(null, copy)
            db.photos.prune(db.items(), db.recipes(), now = System.currentTimeMillis() + 90_000_000)
            assertArrayEquals(bytes, db.photos.read(requireNotNull(copy.photo)))
            assertEquals(copy, db.recipes().single())
        }
    }

    @Test fun upgradingOriginalKitchenPreservesBothListsAndRecipeIdentityAcrossEdits() {
        context.openOrCreateDatabase("kitchen.db", 0, null).use { old ->
            old.execSQL("""CREATE TABLE food (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, quantity TEXT NOT NULL,
                unit TEXT NOT NULL, place TEXT NOT NULL, expires TEXT, shopping INTEGER NOT NULL, checked INTEGER NOT NULL,
                CHECK (shopping = 1 OR checked = 0))""")
            old.execSQL("INSERT INTO food VALUES ('p','Milk','0.250','L','Fridge','2030-04-10',0,0)")
            old.execSQL("INSERT INTO food VALUES ('s','Peas','1','bag','Freezer',null,1,1)")
            old.version = 1
        }
        val food = listOf(Food("p", "Milk", "0.250".toBigDecimal(), "L", Place.Fridge, LocalDate.parse("2030-04-10"), createdAt = 0),
            Food("s", "Peas", unit = "bag", place = Place.Freezer, shopping = true, checked = true, createdAt = 0))
        val recipe = Recipe(title = "Bread", ingredients = listOf(Ingredient("Milk", 1.5, "cup", "warm", "Whole milk"),
            Ingredient("Salt")), steps = listOf(RecipeStep("Mix"), RecipeStep("Bake")),
            servings = 5, favorited = true, tags = listOf("Breakfast"), caloriesKcal = 100.0,
            sourceURL = "https://example.org/bread", notes = "Freeze extra")
        KitchenStore(context).use { store ->
            assertEquals(food, store.items())
            store.saveRecipe(recipe)
        }
        val edited = recipe.copy(steps = recipe.steps.reversed(), title = "Toast")
        KitchenStore(context).use { store ->
            assertEquals(recipe, store.recipes().single())
            store.saveRecipe(edited)
        }
        KitchenStore(context).use { store ->
            assertEquals(edited, store.recipes().single())
            assertTrue(edited.matches("milk"))
            assertTrue(edited.matches("break"))
            store.removeRecipe(edited.id)
            assertTrue(store.recipes().isEmpty())
            assertEquals(food, store.items())
        }
    }

    @Test fun parseAmountsWithoutGuessingRangesOrCrossingDimensions() {
        val line = IngredientParser.parse("• 1½ cups of tomatoes, diced")
        assertEquals(Ingredient("tomatoes", 1.5, "cups", "diced", id = line.id), line)
        assertEquals("3 cups tomatoes, diced", line.line(2.0))
        assertEquals("2–3 tbsp", IngredientParser.parse("2-3 tbsp sugar").note)
        assertNull(IngredientParser.parse("2-3 tbsp sugar").quantity)
        assertEquals("250 g flour", IngredientParser.parse("250g flour").line())
        assertEquals("1.5", amountFrom("1 1/2")?.toPlainString())
        assertNull(amountFrom("1/0"))
        assertNull(Units.convert(1.0, "grams", "cups"))
        assertEquals(1000.0, Units.convert(1.0, "kg", "grams")!!, 0.001)
        assertEquals(3.0, Units.convert(1.0, "tbsp", "teaspoons")!!, 0.001)
    }

    @Test fun sharedIngredientExamples() {
        val matcher = IngredientMatch(context.assets)
        val groups = org.json.JSONArray(java.io.File("../../tests/fixtures/ingredient-match-cases.json").readText())
        val failed = mutableListOf<String>()
        for (g in 0 until groups.length()) {
            val rows = groups.getJSONObject(g).getJSONArray("cases")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val stock = row.getString("pantry")
                val ingredient = Ingredient(row.getString("recipe"))
                val actual = matcher.asWritten(stock, ingredient) || matcher.whole(stock, ingredient)
                if (row.getBoolean("matches") != actual) failed.add(row.toString())
            }
        }
        assertTrue(failed.joinToString(), failed.isEmpty())
    }
}
