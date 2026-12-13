package com.georgevina.souschef

import android.app.Application
import android.graphics.Bitmap
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RecipeBackupTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val guest = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
    private fun review(data: String, scope: String = "local") =
        RecipeBackup.review(scope, data.byteInputStream(), app.cacheDir)

    @Test fun exportMatchesPortableSchemaAndOmitsKitchenAndPublicationState() {
        val source = Recipe(title = "Soupe à l’oignon", summary = "Dinner", tags = listOf("Hot", "Soup"),
            servings = 3, totalTimeMinutes = 34, notes = "Chill\nthen bake", sourceURL = "https://example.org/soup",
            caloriesKcal = 150.0, proteinGrams = 8.2, carbsGrams = 12.0, fatGrams = 7.0,
            favorited = true, lastCookedAt = 20, createdAt = 10, communityAuthor = "private",
            ingredients = listOf(Ingredient("onions", 1.5, "cups", "chopped", "private")),
            steps = listOf(RecipeStep("Chop"), RecipeStep("Fry")), photo = "private")
        val image = PhotoCodec.encode(Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888))
        val out = ByteArrayOutputStream()
        assertEquals(1, RecipeBackup.write(listOf(Recipe(title = "Second", photo = "gone"), source), out) {
            if (it == source.photo) image else null
        })
        val json = out.toString("UTF-8")
        val first = JSONObject(json).getJSONArray("recipes").getJSONObject(0)
        assertEquals(setOf("title", "description", "tags", "servings", "totalTimeMinutes", "notes", "sourceUrl",
            "caloriesKcal", "proteinGrams", "carbsGrams", "fatGrams", "ingredients", "steps", "photoDataUrl"),
            first.keys().asSequence().toSet())
        assertEquals(setOf("name", "quantity", "unit", "note"),
            first.getJSONArray("ingredients").getJSONObject(0).keys().asSequence().toSet())
        assertEquals("Fry", first.getJSONArray("steps").getString(1))
        assertFalse(json.contains("private"))
        assertFalse(json.contains(source.id))
        val raw = first.getString("photoDataUrl")
        assertTrue(raw.startsWith("data:image/jpeg;base64,"))
        val blob = Base64.getDecoder().decode(raw.substringAfter(','))
        assertTrue(blob.size < 500_000)
        assertEquals(1024, PhotoCodec.decode(blob, 1024).width)
        KitchenStore(app).use { db ->
            db.saveRecipe(source)
            review(json).use { preview ->
                assertEquals(listOf(source.title, "Second"), preview.titles)
                assertEquals(listOf(source), db.recipes())
                preview.applyTo(db)
                assertThrows(IllegalStateException::class.java) { preview.applyTo(db) }
            }
            val copy = db.recipes().single { it.id != source.id && it.title == source.title }
            assertNotEquals(source.ingredients.single().id, copy.ingredients.single().id)
            assertNotEquals(source.steps.first().id, copy.steps.first().id)
            assertNotNull(db.photos.read(copy.photo!!))
            assertEquals(source.copy(id = copy.id, createdAt = copy.createdAt, updatedAt = copy.updatedAt,
                photo = copy.photo, lastCookedAt = null, favorited = false, communityAuthor = "",
                steps = source.steps.mapIndexed { i, step -> step.copy(id = copy.steps[i].id) },
                ingredients = listOf(source.ingredients.single().copy(id = copy.ingredients.single().id, mappingLabel = ""))), copy)
            assertEquals(3, db.recipes().size)
        }
    }

    @Test fun acceptsBareArraysAndWebObjectsWithoutTrustingIdsOriginsOrInvalidImages() {
        val recipe = """{"title":" Soup ","id":"untrusted","notes":null,"servings":0,"totalTimeMinutes":-1,"ingredients":["2 cups milk",
            {"name":"rice","quantity":0,"mappingLabel":"secret"},null],"steps":["Cook",{"text":"Stir"},{"text":""}],
            "photoDataUrl":"data:image/jpeg;base64,broken","communityOrigin":{"id":"private"},"favorited":true}"""
        KitchenStore(app, guest).use { db ->
            for (document in listOf("[$recipe,{},null]", """{"version":2,"recipes":[$recipe,{},null],"unknown":[false]}""")) {
                review(document, guest.database).use {
                    assertEquals(1, it.count)
                    assertEquals(2, it.skipped)
                    assertEquals(1, it.missingPhotos)
                    it.applyTo(db)
                }
            }
            val recipes = db.recipes()
            assertEquals(2, recipes.map { it.id }.distinct().size)
            assertEquals(2, CloudSync(db, Placement(app.assets)).pending())
            for (copy in recipes) {
                assertNotEquals("untrusted", copy.id)
                assertEquals("Soup", copy.title)
                assertEquals("", copy.notes)
                assertFalse(copy.favorited)
                assertNull(copy.photo)
                assertNull(copy.servings)
                assertNull(copy.totalTimeMinutes)
                assertEquals(2.0, copy.ingredients.first().quantity)
                assertEquals("milk", copy.ingredients.first().name)
                assertNull(copy.ingredients.last().quantity)
                assertEquals("", copy.ingredients.last().mappingLabel)
                assertEquals(listOf("Cook", "Stir"), copy.steps.map { it.text })
            }
            assertTrue(db.communityCopies().isEmpty())
        }
    }

    @Test fun enforcesIosEntryAndLineLimitsBeforeSaving() {
        val lines = List(201) { "\"Spice\"" }.joinToString()
        val later = List(500) { """{"title":"$it"}""" }.joinToString()
        review("""[{"title":"First","ingredients":[$lines],"steps":[$lines]},$later]""").use { preview ->
            assertEquals(500, preview.count)
            assertEquals(2, preview.trimmed)
            assertEquals(1, preview.skipped)
            KitchenStore(app).use { db ->
                preview.applyTo(db)
                val all = db.recipes()
                assertEquals(500, all.size)
                assertFalse(all.any { it.title == "499" })
                val first = all.single { it.title == "First" }
                assertEquals(200, first.ingredients.size)
                assertEquals(200, first.steps.size)
            }
        }
    }

    @Test fun malformedOversizedAndTruncatedDocumentsNeverProduceAReview() {
        val valid = """[{"title":"One"}]"""
        for (data in listOf("", "{}", """{"recipes":null}""", valid.dropLast(1), "$valid x",
                """{"recipes":$valid,"recipes":$valid}""", """[{"title":"${"a".repeat(130_000)}"}]""",
                """[{"title":"x","ignored":"${"a".repeat(1_610_000)}"}]""")) {
            assertThrows(Exception::class.java) { review(data).close() }
        }
        review("[]").use { assertEquals(0, it.count) }
    }

    @Test fun scopeChangesCancellationAndWriteErrorsPreserveExistingKitchen() {
        val original = Recipe(title = "One", notes = "Original")
        val data = """[{"title":"One"},{"title":"Fail"}]"""
        val offline = OfflineKitchen(guest.database, 123)
        KitchenStore(app, guest).use { db ->
            db.saveRecipe(original)
            val cancelled = review(data, guest.database)
            cancelled.close()
            assertThrows(IllegalStateException::class.java) { cancelled.applyTo(db) }
            review(data, guest.database).use { preview ->
                KitchenStore(app, offline).use { other ->
                    assertThrows(IllegalStateException::class.java) { preview.applyTo(other) }
                }
                db.writableDatabase.execSQL("""CREATE TRIGGER abort_import BEFORE INSERT ON recipes
                    WHEN NEW.data LIKE '%Fail%' BEGIN SELECT RAISE(ABORT,'fixture'); END""")
                assertThrows(android.database.SQLException::class.java) { preview.applyTo(db) }
            }
            assertEquals(listOf(original), db.recipes())
        }
    }

    @Test fun storageLabelReflectsCloudRolesServerAndOfflineCopies() {
        val server = ServerStatus(host = "kitchen.example")
        assertEquals("This device", KitchenState().storageLabel(null, server))
        val cloud = KitchenState(selected = guest.database)
        assertTrue(cloud.storageLabel(guest, server).endsWith("Shared"))
        val owner = guest.copy(owner = guest.account, shared = false)
        assertTrue(cloud.storageLabel(owner, server).endsWith("Owner"))
        assertTrue(cloud.copy(people = emptyList()).storageLabel(owner, server).endsWith("Personal"))
        assertEquals("Offline kitchen · This device", cloud.copy(offline = true).storageLabel(null, server))
        assertEquals("kitchen.example · Home", KitchenState(selected = "server-test", serverName = "Home").storageLabel(null, server))
    }
}
