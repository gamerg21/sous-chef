package com.georgevina.souschef

import android.app.Application
import android.content.Intent
import android.database.SQLException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecipeInboxTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun linksWithTitlesAndRecipesWithSourceLinksHaveDifferentDestinations() {
        fun share(message: String) = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, message)
        val link = "https://example.com/omelette"
        val short = share("Omelette\n$link")
        assertEquals(link, SharedRecipe("1", short.recipeInput()!!).link)
        assertNull(SharedRecipe("2", "Omelette\n2 eggs\n$link").link)
        assertNull(SharedRecipe("3", "$link $link").link)
        assertNull(share("x".repeat(MAX_RECIPE_INPUT + 1)).recipeInput())
        assertNull(share("no").setAction(Intent.ACTION_VIEW).recipeInput())
        assertNull(share("no").setType("image/png").recipeInput())
        assertNull(share(" ").recipeInput())
    }

    @Test fun sixToCurrentUpgradeAndInboxAreLocalOrderedAndAtomic() {
        val key = HouseholdKey("guest", "owner", "SousChefAndroidTest", true, "development")
        val previous = Recipe(title = "Original")
        val food = Food(name = "Local bread")
        KitchenStore(app).use { db ->
            db.saveRecipe(previous)
            db.save(food)
            db.writableDatabase.execSQL("DROP TABLE recipe_inbox")
            db.writableDatabase.execSQL("DROP TRIGGER unlink_community")
            db.writableDatabase.execSQL("DROP TABLE community_links")
            db.writableDatabase.beforeLabels()
            db.writableDatabase.version = 6
        }
        val id = KitchenStore(app).use { db ->
            assertEquals(13, db.writableDatabase.version)
            assertEquals(food, db.items().single())
            assertEquals(previous, db.recipes().single())
            assertTrue(db.enqueueRecipe("First"))
            assertTrue(db.enqueueRecipe("First"))
            assertTrue(db.enqueueRecipe("Second"))
            db.nextImport()!!.id
        }
        KitchenStore(app, key).use { db ->
            assertNull(db.nextImport())
            assertTrue(db.enqueueRecipe("Household"))
            assertEquals(0, CloudSync(db, Placement(app.assets)).pending())
        }
        KitchenStore(app).use { db ->
            assertEquals(SharedRecipe(id, "First"), db.nextImport())
            assertThrows(SQLException::class.java) { db.importRecipe(previous.copy(title = "Collision"), id) }
            assertThrows(SQLException::class.java) { db.importRecipe(Recipe(title = "Bad photo", photo = "missing"), id) }
            assertEquals(id, db.nextImport()?.id)
            assertEquals(previous, db.recipes().single())
            db.importRecipe(Recipe(title = "First"), id)
            assertThrows(SQLException::class.java) { db.importRecipe(Recipe(title = "Double save"), id) }
            assertEquals(2, db.recipes().size)
            val next = db.nextImport()!!
            assertEquals("Second", next.text)
            db.finishImport(next.id)
            assertNull(db.nextImport())
        }
    }
}
