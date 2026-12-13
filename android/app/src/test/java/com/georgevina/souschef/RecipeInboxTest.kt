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

    @Test fun shareTargetsOnlyReadSingleWebUris() {
        fun clip(uri: String) = Intent(Intent.ACTION_SEND).setType("text/uri-list").apply {
            clipData = android.content.ClipData.newRawUri("Link", android.net.Uri.parse(uri))
        }
        val page = "https://example.com/Pie?id=1#step"
        assertEquals(page, clip(page).recipeInput())
        assertNull(clip("file:///private").recipeInput())
        assertNull(clip("content://example.com/private").recipeInput())
        assertNull(clip("https://user@example.com/").recipeInput())
        assertNull(clip(page).setType("application/json").recipeInput())
        assertNull(clip(page).apply { clipData!!.addItem(android.content.ClipData.Item("other")) }.recipeInput())
    }

    @Test fun trackingLinksMatchWithoutConflatingDifferentRecipes() {
        val saved = "https://example.com/Pie?id=1&id=2".recipePage()
        assertNotNull(saved)
        assertEquals(saved, "http://www.EXAMPLE.com/Pie///?Utm_Source=mail&id=1&FBCLID=A&id=2&gclid=x#top".recipePage())
        for (path in listOf("pie?id=1&id=2", "Pie?id=2&id=1", "Pie?id=1", "Pie?id=1&id=2&ref=3"))
            assertNotEquals(saved, "https://example.com/$path".recipePage())
        assertNotEquals("https://example.org/a/b".recipePage(), "https://example.org/a%2Fb".recipePage())
        assertNotEquals("https://example.org/a?q=+".recipePage(), "https://example.org/a?q=%2B".recipePage())
        assertNull("souschef://pie".recipePage())
    }

    @Test fun onlyTheCurrentSavedPageConsumesAnInboxEntry() {
        val saved = Recipe(title = "My notes", sourceURL = "https://example.org/toast?dish=1")
        val share = "Toast\nhttp://www.example.org/toast/?utm_ref=mail&dish=1"
        KitchenStore(app).use { db ->
            db.saveRecipe(saved)
            assertTrue(db.enqueueRecipe(share))
            assertTrue(db.enqueueRecipe(saved.sourceURL + "#details"))
            assertTrue(db.enqueueRecipe("https://example.org/toast?dish=2"))
            val first = db.nextImport()!!
            assertEquals(share, first.text)
            assertNull(db.resolveShare(first.copy(id = "wrong")))
            assertEquals(first, db.nextImport())
            db.removeRecipe(saved.id)
            assertNull(db.resolveShare(first))
            assertEquals(first, db.nextImport())
            db.saveRecipe(saved)
            assertEquals(saved.id, db.resolveShare(first))
            assertEquals(saved, db.recipes().single())
            assertNull(db.resolveShare(first))
            val next = db.nextImport()!!
            assertEquals("https://example.org/toast?dish=2", next.text)
            assertNull(db.resolveShare(next))
            assertEquals(next, db.nextImport())
        }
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
            assertEquals(16, db.writableDatabase.version)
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
