package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunityUpdatesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val origin = "https://recipes.example.com/custom"
    private val config by lazy { CommunityConfig(app).apply { select(this@CommunityUpdatesTest.origin) } }
    private val recipe = Recipe(title = "Pear jam", ingredients = listOf(Ingredient("Pears")),
        steps = listOf(RecipeStep("Simmer.")), communityAuthor = "Orchard")
    private val listing = Publication("jam", 1, PublicCook("cook", "Orchard"), recipe.title,
        "", emptyList(), listOf("Pears"), "", 0, 0, 0, null, null)
    private val first = PublishedRecipe(origin, listing, recipe, null, emptyList())
    private val next = first.copy(listing = listing.copy(revision = 2),
        recipe = recipe.copy(title = "Spiced jam", tags = listOf("fruit"), servings = 3, totalTimeMinutes = 20,
            summary = "New summary", sourceURL = "https://example.com/replaced",
            ingredients = listOf(Ingredient("Ginger"), Ingredient("  PEARS ", 3.0)),
            steps = listOf(RecipeStep("Grate."), RecipeStep("Simmer."))))
    private fun KitchenStore.offer(revision: Int = 2) =
        CopyUpdate("local", communityCopies().values.single(), revision, recipes().single())

    @Test fun schemaNinePreservesCopyDismissalUndoAndLaterRevision() {
        val saved = KitchenStore(app).use { db ->
            val local = db.copyPublication(first)
            db.writableDatabase.beforeCommunityUpdates()
            db.writableDatabase.version = 9
            local
        }
        KitchenStore(app).use { db ->
            assertEquals(14, db.readableDatabase.version)
            val update = db.offer()
            assertEquals(CommunityCopy(origin, "jam", 1, saved), update.copy)
            db.resolveUpdate(update, null)
            assertEquals(update.recipe, db.recipes().single())
            db.deleteRecipe(update.recipe)
            db.deletions.undo(db, requireNotNull(db.deletions.latest))
        }
        KitchenStore(app).use { db ->
            val offer = db.offer(3)
            assertEquals(2, offer.copy.dismissed)
            assertEquals(1, offer.copy.revision)
            val state = KitchenState(copies = db.communityCopies(), recipes = db.recipes())
            config.accept(origin)
            val results = UpdateStatus("local", origin, mapOf("jam" to 2))
            assertTrue(results.pending(state, config).isEmpty())
            assertEquals(offer, results.copy(latest = mapOf("jam" to 3)).pending(state, config).single())
            db.resolveUpdate(offer, next.copy(listing = listing.copy(revision = 3)))
            assertEquals(offer.copy.copy(revision = 3, dismissed = 0, author = "cook"), db.offer().copy)
            assertEquals(saved, db.recipes().single().id)
        }
    }

    @Test fun replacementPreservesLocalFieldsReferencesAndPhotoWhenInlineDataIsUnavailable() {
        KitchenStore(app).use { db ->
            val id = db.copyPublication(first.copy(image = byteArrayOf(1, 2, 3)))
            val original = db.recipes().single()
            val saved = original.copy(title = "Mine", lastCookedAt = 500, favorited = true, notes = "Private",
                caloriesKcal = 40.0, proteinGrams = 9.0, sourceURL = "https://example.com/original",
                ingredients = listOf(original.ingredients.single().copy(mappingLabel = "Garden pears")))
            db.saveRecipe(saved)
            val meal = PlannedMeal(id, LocalDate.of(2030, 7, 1), MealSlot.Lunch, 3)
            val grocery = Food(name = "Pears", shopping = true, recipeId = id)
            db.saveMeal(meal)
            db.save(grocery)
            db.resolveUpdate(db.offer(), next.copy(hasPhoto = true))
            val actual = db.recipes().single()
            assertEquals(saved.id, actual.id)
            assertEquals(saved.createdAt, actual.createdAt)
            assertEquals(saved.sourceURL, actual.sourceURL)
            assertEquals("Spiced jam", actual.title)
            assertEquals("New summary", actual.summary)
            assertEquals(3, actual.servings)
            assertEquals(listOf("fruit"), actual.tags)
            assertEquals(saved.lastCookedAt, actual.lastCookedAt)
            assertTrue(actual.favorited)
            assertEquals(saved.notes, actual.notes)
            assertEquals(saved.caloriesKcal, actual.caloriesKcal)
            assertEquals(saved.proteinGrams, actual.proteinGrams)
            assertEquals(saved.photo, actual.photo)
            assertEquals("Garden pears", actual.ingredients.last().mappingLabel)
            assertEquals(saved.ingredients.single().id, actual.ingredients.last().id)
            assertEquals(saved.steps.single().id, actual.steps.last().id)
            assertEquals(meal, db.meals().single())
            assertEquals(id, db.items().single().recipeId)
            db.resolveUpdate(db.offer(3), next.copy(listing = listing.copy(revision = 3)))
            assertNull(db.recipes().single().photo)
        }
    }

    @Test fun staleWrongKitchenAuthorOriginOrActiveCookCannotReplaceCopy() {
        KitchenStore(app).use { db ->
            db.copyPublication(first)
            val change = db.offer()
            fun rejected(update: CopyUpdate, detail: PublishedRecipe) {
                assertTrue(runCatching { db.resolveUpdate(update, detail) }.exceptionOrNull() is SQLException)
                assertEquals(1, db.offer().copy.revision)
            }
            rejected(change.copy(kitchen = "other"), next)
            rejected(change, next.copy(origin = "https://other.example"))
            rejected(change, next.copy(listing = next.listing.copy(author = PublicCook("other", "Someone"))))
            rejected(change, next.copy(listing = next.listing.copy(id = "another")))
            rejected(change, first)
            val cooking = CookSession(change.recipe.id, 1.0, page = 2, showing = false)
            db.updateSession(cooking)
            rejected(change, next)
            assertEquals(cooking, db.cookSession())
            db.updateSession(null)
            db.saveRecipe(change.recipe.copy(title = "A later edit"))
            rejected(change, next)
            assertEquals("A later edit", db.recipes().single().title)
        }
    }

    @Test fun rollbackIncludesPhotoAndRevisionWhenTrackingWriteFails() {
        KitchenStore(app).use { db ->
            db.copyPublication(first)
            val before = db.offer()
            val bytes = byteArrayOf(6, 7, 8)
            db.writableDatabase.execSQL("""CREATE TRIGGER stop BEFORE UPDATE ON community_links
                BEGIN SELECT RAISE(ABORT, 'Test failure'); END""")
            assertTrue(runCatching { db.resolveUpdate(before, next.copy(image = bytes)) }.isFailure)
            assertEquals(before, db.offer())
            assertNull(db.photos.read(photoDigest(bytes)))
        }
    }

    @Test fun batchesUseOnlyPublicIdsMissingOrInvalidResultsAreNeverApplied() = runBlocking {
        val batches = mutableListOf<List<String>>()
        val client = CommunityClient(origin, app.cacheDir) { url ->
            assertEquals("/custom/api/v2/revisions", url.encodedPath)
            assertEquals(setOf("ids"), url.queryParameterNames)
            val ids = url.queryParameter("ids")!!.split(",")
            batches.add(ids)
            JSONObject().put("revisions", JSONObject().apply {
                for (id in ids) put(id, if (id == "id-1") JSONObject.NULL else 5)
            })
        }
        val ids = (1..202).map { "id-$it" }
        val current = client.revisions(ids + ids)
        assertEquals(listOf(100, 100, 2), batches.map { it.size })
        assertEquals(201, current.size)
        assertFalse("id-1" in current)
        assertTrue(runCatching { client.revisions(listOf("oops,other")) }.isFailure)
        for (bad in listOf("1.5", "-1", "\"3\"", "0")) {
            val invalid = CommunityClient(origin, app.cacheDir) { JSONObject("""{"revisions":{"id":$bad}}""") }
            assertTrue(runCatching { invalid.revisions(listOf("id")) }.isFailure)
        }
    }

    @Test fun throttleIsScopedToServiceAndKitchenAndRetriesOutageImmediately() = runBlocking {
        val copy = CommunityCopy(origin, "jam", 1, recipe.id, author = "cook")
        var state = KitchenState(recipes = listOf(recipe), copies = mapOf((origin to "jam") to copy))
        var calls = 0
        val client = CommunityClient(origin, app.cacheDir) {
            if (++calls == 1) throw IOException("offline")
            JSONObject("""{"revisions":{"jam":2}}""")
        }
        val updates = CommunityUpdates(this, config, { state }, { client }) { _, _, _ -> error("No writes") }
        suspend fun check(time: Long): UpdateStatus {
            updates.check(now = time)
            return withTimeout(5000) { updates.changes.first { !it.checking } }
        }
        check(1000)
        assertEquals(0, calls)
        config.accept(origin)
        assertNotNull(check(1000).message)
        assertEquals(1, check(1001).pending(state, config).size)
        check(901000)
        assertEquals(2, calls)
        check(901001)
        check(0)
        assertEquals(4, calls)
        state = state.copy(selected = "other")
        check(1)
        assertEquals(5, calls)
        config.hide(true, "cook", "Blocked")
        assertTrue(check(2).pending(state, config).isEmpty())
        config.hide(true, "cook", null)
        config.select("https://other.example")
        assertTrue(check(3).pending(state, config).isEmpty())
        assertEquals(5, calls)
    }

    @Test fun switchingKitchensDuringDownloadDiscardsTheResult() = runBlocking {
        val copy = CommunityCopy(origin, "jam", 1, recipe.id)
        var state = KitchenState(recipes = listOf(recipe), copies = mapOf((origin to "jam") to copy))
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val client = CommunityClient(origin, app.cacheDir) { url ->
            if (url.pathSegments.last() == "revisions") JSONObject("""{"revisions":{"jam":2}}""")
            else {
                started.complete(Unit)
                finish.await()
                JSONObject("""{"id":"jam","title":"New jam","revision":2,"author":{"id":"cook","name":"Orchard"},
                    "snapshot":{"title":"New jam","version":1,"ingredients":[],"steps":[]}}""")
            }
        }
        var writes = 0
        val updates = CommunityUpdates(this, config, { state }, { client }) { _, _, _ -> writes++ }
        config.accept(origin)
        updates.check()
        val change = withTimeout(5000) { updates.changes.first { !it.checking }.pending(state, config).single() }
        updates.resolve(change, true)
        withTimeout(5000) { started.await() }
        state = state.copy(selected = "second")
        finish.complete(Unit)
        withTimeout(5000) { updates.changes.first { it.working == null } }
        assertEquals(0, writes)
        assertTrue(updates.changes.value.pending(state, config).isEmpty())
    }

    @Test fun saveSendsNoTokenNoPrivateFieldsAndUsesSeparateKeys() {
        val requests = mutableListOf<okhttp3.Request>()
        val client = CommunityClient(origin, app.cacheDir, publicTransport = CommunityTransport { request ->
            requests.add(request)
            CommunityReply(200, JSONObject().put("saveCount", 2))
        })
        assertNull(client.countSave("jam", config))
        assertTrue(requests.isEmpty())
        config.accept(origin)
        assertEquals(2, client.countSave("jam", config))
        val req = requests.single()
        assertNull(req.header("Authorization"))
        assertEquals("$origin/api/v2/save", req.url.toString())
        val buffer = Buffer()
        requireNotNull(req.body).writeTo(buffer)
        val body = JSONObject(buffer.readUtf8())
        assertEquals(setOf("clientKey", "id"), body.keys().asSequence().toSet())
        val key = body.getString("clientKey")
        assertTrue(key.matches(Regex("[a-f0-9]{64}")))
        assertEquals(key, CommunityConfig(app).clientKey(origin, "save"))
        assertNotEquals(key, config.clientKey("https://other.example", "save"))
        assertNotEquals(key, config.clientKey(origin, "report"))
        config.select("https://other.example")
        assertNull(client.countSave("jam", config))
        assertEquals(1, requests.size)
    }
}
