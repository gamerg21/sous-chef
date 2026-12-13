package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

internal class CommunityKitchen : ServerWriter {
    override val session = ServerSession(serverAddress("https://server.example.org")!!, "member@example.org", "A".repeat(43))
    val home = ServerHome("kitchen", "Orchard", "owner", false)
    val key = session.key(home)
    var active = true
    var viewer: String? = "tester"
    var saved = false
    var revision = 2
    var switched = false
    val calls = mutableListOf<String>()
    val route = ServerCommunity(key, home, session.base.toString(), session.email, { active }) { this }
    override fun homes() = listOf(home)
    override fun upload(bytes: ByteArray): String = error("unexpected upload")
    override fun photo(path: String): ByteArray = error("unexpected download")
    override fun absent(home: ServerHome, records: JSONArray): Set<String> = error("unexpected prune")
    override fun commit(batch: JSONObject): JSONObject = error("unexpected upload")
    override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
        require(home == this.home)
        val result = JSONObject()
        return when (operation) {
            "inventory:list", "shoppingList:get" -> result.put("items", JSONArray())
            "recipes:list" -> result.put("recipes", JSONArray().apply {
                if (saved) put(JSONObject("""{"id":"serverPie","title":"Pear pie","ingredients":[],"steps":[]}"""))
            })
            "mealPlan:list" -> result.put("entries", JSONArray())
            "expiry:list" -> result.put("outcomes", JSONArray())
            else -> error(operation)
        }
    }
    override fun community(operation: String, args: JSONObject): JSONObject {
        calls.add(operation)
        if (operation in setOf("recipe", "saveRecipe", "feed", "followingFeed"))
            require(args.getString("householdId") == home.id)
        else require(!args.has("householdId"))
        require(!args.has("clientKey") && !args.has("token") && !args.has("email"))
        val item = JSONObject("""{"id":"pie","title":"Pear pie","revision":$revision,"saved":$saved,
            "author":{"id":"cook","name":"Pat"},"viewer":{"own":false,"following":false},
            "snapshot":{"version":1,"title":"Pear pie","ingredients":[],"steps":[]}}""")
        if (saved) item.put("savedRecipeId", "serverPie")
        if (switched) active = false
        return when (operation) {
            "me" -> JSONObject().put("connected", viewer != null).put("configured", true)
                .put("me", viewer?.let { JSONObject().put("id", it).put("name", "Kim") })
            "tags" -> JSONObject("""{"tags":[{"tag":"Pie","count":1}]}""")
            "hidden" -> JSONObject("""{"recipes":[],"authors":[]}""")
            "feed", "followingFeed" -> JSONObject().put("available", true).put("recipes", JSONArray().put(item))
            "recipe" -> item
            "saveRecipe" -> {
                require(!saved && args.getString("recipeId") == "pie")
                saved = true
                throw IOException("Lost receipt")
            }
            "like" -> JSONObject("""{"liked":true,"likeCount":1}""")
            "hide", "report" -> JSONObject().put("success", true)
            else -> error(operation)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerCommunityTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun lostReplyResumesDownloadWithoutUploadingEditsOrRevivingDeletion() = runBlocking {
        val api = CommunityKitchen()
        val client = api.route.client(app.cacheDir, null)
        val detail = client.detail("pie")
        val rules = Placement(app.assets)
        val draft = Recipe(title = "Private draft")
        KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            db.saveRecipe(draft)
            assertTrue(runCatching { api.route.save(db, rules, detail) }.exceptionOrNull() is IOException)
            assertTrue(api.saved)
            assertEquals(listOf(draft.id), db.recipes().map { it.id })
        }
        KitchenStore(app, api.key).use { db ->
            val id = api.route.save(db, rules, detail)
            assertNotEquals("serverPie", id)
            assertEquals(id, db.serverRecipeIds()[client.detail("pie").serverRecipeId])
            assertEquals(setOf(id, draft.id), db.recipes().map { it.id }.toSet())
            assertTrue(client.page(Feed()).rows.single().saved)
            db.deleteRecipe(db.recipes().single { it.id == id })
            assertTrue(runCatching { api.route.save(db, rules, detail) }.exceptionOrNull() is CommunityProblem)
            assertEquals(listOf(draft.id), db.recipes().map { it.id })
        }
        assertEquals(1, api.calls.count { it == "saveRecipe" })
    }

    @Test fun identityChangeStaleKitchenAndStalePublicationPreventWrites() = runBlocking {
        val api = CommunityKitchen()
        val client = api.route.client(app.cacheDir, api.route.account().profile)
        val detail = client.detail("pie")
        assertEquals("pie", client.page(Feed("following")).rows.single().id)
        assertTrue(client.social!!.like(detail.listing).liked)
        api.viewer = "other"
        assertTrue(runCatching { client.social.like(detail.listing) }.exceptionOrNull() is CommunityProblem)
        assertEquals(1, api.calls.count { it == "like" })
        api.revision++
        assertTrue(runCatching { api.route.ensureSaved(detail) }.exceptionOrNull() is CommunityProblem)
        assertFalse(api.saved)
        api.switched = true
        assertTrue(runCatching { client.page(Feed()) }.exceptionOrNull() is CommunityProblem)
        val count = api.calls.size
        assertTrue(runCatching { api.route.hide(true, "cook", "Pat", true) }.isFailure)
        assertEquals(count, api.calls.size)
    }

    @Test fun guestReportHasNoDeviceKeyAndOfflineBlocksSurviveServerRefresh() = runBlocking {
        val api = CommunityKitchen().apply { viewer = null }
        val client = api.route.client(app.cacheDir, api.route.account().profile)
        assertNull(client.social)
        val target = ReportTarget(client.origin, client.detail("pie").listing)
        assertEquals(ReportOutcome.Received, api.route.report(target, null, ReportReason.Spam, ""))
        val config = CommunityConfig(app, newId())
        val origin = api.route.origin
        config.hide(true, "a", "Pending", origin)
        config.serverFilters(origin, mapOf(true to mapOf("b" to "Server")))
        assertEquals(setOf("a", "b"), config.hidden(true, origin).keys)
        config.serverFilters(origin, api.route.hidden())
        assertEquals(mapOf("a" to "Pending"), config.hidden(true, origin))
        assertTrue(config.hidden(true).isEmpty())
        config.serverFilter(origin, true, "a", null)
        assertTrue(config.hidden(true, origin).isEmpty())
    }
}
