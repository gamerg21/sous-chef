package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class CommunityTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val listing = """{"id":"public","revision":2,"author":{"id":"baker","name":"Chef"},
        "title":"Pie","tags":["baking"],"ingredientNames":["Apples"],"saveCount":5,
        "snapshot":{"version":1,"title":"Apple pie","sourceUrl":"https://example.com/pie","id":"existing",
        "photo":"not-a-local-key","photoDataUrl":"data:image/jpeg;base64,INVALID","favorited":true,
        "notes":"ignored","ingredients":[{"name":"Apples","quantity":1,"unit":"lb","mappingLabel":"private"}],
        "steps":[{"text":"Bake.","id":"remote-step"}]},"tips":[{"rating":4,"tip":"Use cinnamon",
        "author":{"id":"taster","name":"Guest"}}]}"""

    private fun client(origin: String = COMMUNITY) = CommunityClient(origin, app.cacheDir) { JSONObject(listing) }

    @Test fun missingFeedConfirmsLegacyBeforeSearchAndKeepsInlineSnapshotOutOfTheCard() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        val api = CommunityClient("https://example.org/base", app.cacheDir, publicTransport = CommunityTransport {
            error("No save counts on old services")
        }) { url ->
            calls.add(url)
            when (url.encodedPath) {
                "/base/api/v2/recipes" -> throw MissingJsonEndpoint()
                "/base/api/v1/recipes" -> JSONObject("""{"recipes":[$listing]}""")
                "/base/api/v1/recipes/public" -> JSONObject(listing)
                else -> error("Unexpected request")
            }
        }
        val page = api.page(Feed(search = "  Apple & pear  "))
        assertTrue(api.legacy)
        assertNull(page.cursor)
        assertEquals("1", calls[1].queryParameter("limit"))
        assertEquals(setOf("limit", "search"), calls.last().queryParameterNames)
        assertEquals("Apple & pear", calls.last().queryParameter("search"))
        val card = page.rows.single()
        assertEquals("Apple pie", card.title)
        assertEquals("", card.photo)
        val detail = api.detail(card.id)
        assertEquals("Chef", detail.recipe.communityAuthor)
        assertEquals(2, detail.listing.revision)
        assertTrue(detail.legacy && detail.tips.isEmpty() && detail.recipe.notes.isBlank())
        assertEquals("", detail.recipe.ingredients.single().mappingLabel)
        assertTrue(ReportTarget(detail.origin, card, legacy = true).mail(ReportReason.Other, "").contains("/api/v1/recipes/public"))
        assertNull(api.countSave(card.id, CommunityConfig(app)))
        assertTrue(api.revisions(listOf(card.id)).isEmpty())
        assertEquals(4, calls.size)
    }

    @Test fun missingItemOrFailedProbeNeverSilentlyChangesService() = runBlocking {
        for (response in listOf("ok", "offline", "malformed")) {
            val api = CommunityClient(COMMUNITY, app.cacheDir) { url ->
                require(url.encodedPath.startsWith("/api/v2/"))
                if (url.queryParameter("limit") != "1") throw MissingJsonEndpoint()
                when (response) {
                    "ok" -> JSONObject("""{"recipes":[]}""")
                    "offline" -> throw java.io.IOException()
                    else -> JSONObject()
                }
            }
            assertTrue(runCatching { api.detail("unknown") }.isFailure)
            assertTrue(runCatching { api.page(Feed(tag = "missing")) }.isFailure)
            assertFalse(api.legacy)
        }
    }

    @Test fun anonymousQueriesEncodeFiltersAndExcludePrivateFields() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        val api = CommunityClient("https://example.com/base", app.cacheDir) {
            calls.add(it)
            JSONObject("""{"recipes":[$listing],"cursor":"abc+/&"}""")
        }
        val first = api.page(Feed("top", "Pie & syrup", "baker", "fruit"))
        assertEquals("Chef", first.rows.single().author.name)
        assertEquals(setOf("limit", "search"), calls.single().queryParameterNames)
        assertEquals("Pie & syrup", calls.single().queryParameter("search"))
        assertEquals("/base/api/v2/recipes", calls.single().encodedPath)
        val second = api.page(Feed("hot", author = "baker", tag = "fruit"), first.cursor)
        assertEquals(setOf("limit", "author", "sort", "cursor"), calls.last().queryParameterNames)
        assertEquals(first.cursor, calls.last().queryParameter("cursor"))
        assertNull(second.cursor)
        assertTrue(runCatching { api.detail("../private") }.isFailure)
        assertEquals(2, calls.size)
    }

    @Test fun datesSurviveBothTipResponsesAndBadDatesKeepTheTip() = runBlocking {
        val stamp = "2026-08-15T13:01:00.123Z"
        val expected = java.time.Instant.parse(stamp).toEpochMilli()
        var date: Any? = stamp
        val api = CommunityClient(COMMUNITY, app.cacheDir) {
            JSONObject(listing).apply { getJSONArray("tips").getJSONObject(0).put("createdAt", date) }
        }
        assertEquals(expected, api.detail("public").tips.single().createdAtMillis)
        assertEquals(expected, api.tips("public").tips.single().createdAtMillis)
        for (bad in listOf(null, JSONObject.NULL, 42, "unknown", "2026-02-31T00:00:00Z")) {
            date = bad
            val tip = api.tips("public").tips.single()
            assertNull(tip.createdAtMillis)
            assertEquals("Use cinnamon", tip.text)
        }
    }

    @Test fun tipCursorAndSignedInFeedStaySeparateFromSearch() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        val social = CommunitySocial("baker") { path, body ->
            assertEquals("v2/feed/following", path)
            assertEquals("1234", body.getString("cursor"))
            JSONObject("""{"recipes":[$listing],"cursor":"1234"}""")
        }
        val api = CommunityClient(COMMUNITY, app.cacheDir, social) {
            calls.add(it)
            JSONObject(listing).put("cursor", "next&/")
        }
        val page = api.tips("public")
        assertEquals("Use cinnamon", page.tips.single().text)
        assertNull(api.tips("public", page.cursor).cursor)
        assertEquals("/api/v2/recipes/public/tips", calls.first().encodedPath)
        assertEquals("next&/", calls.last().queryParameter("cursor"))
        assertEquals("50", calls.first().queryParameter("limit"))
        assertTrue(runCatching { api.tips("..") }.isFailure)
        assertTrue(runCatching { api.page(Feed("following", search = "pie")) }.isFailure)
        assertTrue(runCatching { client().page(Feed("following")) }.isFailure)
        assertNull(api.page(Feed("following"), "1234").cursor)
        assertEquals(2, calls.size)
    }

    @Test fun preventSelfRatingSelfFollowAndInvalidTipBeforeSubmitting() = runBlocking {
        val data = client().detail("public").copy(viewer = RecipeViewer(false, false, null))
        var writes = 0
        fun social(id: String) = CommunitySocial(id) { _, _ -> writes++; JSONObject() }
        assertTrue(runCatching { social("baker").follow(data.listing.author, true) }.isFailure)
        assertTrue(runCatching { social("baker").rate(data, Made(5, "")) }.isFailure)
        assertTrue(runCatching { social("other").rate(data, Made(0, "")) }.isFailure)
        assertTrue(runCatching { social("other").rate(data, Made(1, "a".repeat(281))) }.isFailure)
        assertTrue(runCatching { social("other").rate(data, null) }.isFailure)
        assertEquals(0, writes)
    }

    @Test fun schemaSevenUpgradeAndSavingAreScopedAndPreserveLocalEdits() = runBlocking {
        val original = Recipe(id = "existing", title = "Private")
        KitchenStore(app).use { db ->
            db.saveRecipe(original)
            db.enqueueRecipe("Pending import")
            db.writableDatabase.execSQL("DROP TRIGGER unlink_community")
            db.writableDatabase.execSQL("DROP TABLE community_links")
            db.writableDatabase.beforeLabels()
            db.writableDatabase.version = 7
        }
        val detail = client().detail("public")
        assertNull(detail.image)
        assertEquals("Use cinnamon", detail.tips.single().text)
        assertTrue(runCatching { client().detail("wrong") }.isFailure)
        val saved = KitchenStore(app).use { db ->
            assertEquals(17, db.readableDatabase.version)
            assertEquals("Pending import", db.nextImport()?.text)
            assertEquals(original, db.recipes().single())
            val id = db.copyPublication(detail)
            val copy = db.recipes().single { it.id == id }
            assertNotEquals(original.id, id)
            assertEquals("Chef", copy.communityAuthor)
            assertEquals("", copy.ingredients.single().mappingLabel)
            assertEquals("", copy.notes)
            assertFalse(copy.favorited)
            assertNull(copy.photo)
            assertNotEquals("remote-step", copy.steps.single().id)
            db.saveRecipe(copy.copy(title = "My edit"))
            id
        }
        KitchenStore(app).use { db ->
            assertEquals(saved, db.copyPublication(detail))
            assertEquals("My edit", db.recipes().single { it.id == saved }.title)
            val other = db.copyPublication(detail.copy(origin = "https://another.example"))
            assertNotEquals(other, saved)
            db.removeRecipe(saved)
            assertEquals(listOf(other), db.communityLinks().values.toList())
            assertNotEquals(saved, db.copyPublication(detail))
            assertTrue(original in db.recipes())
        }
        KitchenStore(app, HouseholdKey("guest", "owner", TEST_ZONE, true, "development")).use { db ->
            assertTrue(db.communityLinks().isEmpty())
            assertNotEquals(saved, db.copyPublication(detail))
        }
    }

    @Test fun failedAssociationRollsBackPhotoAndRecipe() = runBlocking {
        val detail = client().detail("public").copy(image = byteArrayOf(1,2,3))
        KitchenStore(app).use { db ->
            db.writableDatabase.execSQL("""CREATE TRIGGER reject BEFORE INSERT ON community_links
                BEGIN SELECT RAISE(ABORT,'test'); END""")
            assertThrows(SQLException::class.java) { db.copyPublication(detail) }
            assertTrue(db.recipes().isEmpty())
            assertNull(db.photos.read(photoDigest(detail.image!!)))
        }
    }

    @Test fun configurationIsOriginScopedAndUnsafeAddressesRejected() {
        listOf("http://example.com", "https://foo.local", "https://example.com?auth=abc",
            "https://127.0.0.1", "https://user@example.com", "https://example.com/#account").forEach {
            assertNull(communityOrigin(it))
        }
        val config = CommunityConfig(app)
        config.hide(true, "1", "Baker")
        config.hide(false, "1", "Cake")
        config.select("https://example.com/")
        assertTrue(config.hidden(true).isEmpty())
        config.select("")
        assertEquals("Baker", config.hidden(true)["1"])
        config.hide(true, "1", null)
        assertTrue(config.hidden(true).isEmpty())
        assertEquals("Cake", config.hidden(false)["1"])
    }
}
