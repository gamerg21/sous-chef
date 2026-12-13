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
    var pantryTag: String? = null
    var legacy = false
    var accountFailure: IOException? = null
    var legacyDraft: JSONObject? = null
    var active = true
    var viewer: String? = "tester"
    var moderator = false
    var saved = false
    var revision = 2
    var savedRevision = 1
    var dismissed = 0
    var guarded = true
    var droppedReply = false
    var switched = false
    var publication: String? = null
    var publishBody: JSONObject? = null
    val calls = mutableListOf<String>()
    val route = ServerCommunity(key, home, session.base.toString(), session.email, { active }) { this }
    override fun homes() = listOf(home)
    override fun createCommunityCopy(args: JSONObject): String {
        calls.add("create")
        require(args.required("householdId") == home.id && args.getString("visibility") == "private")
        legacyDraft = args
        if (droppedReply) throw IOException("Lost response")
        saved = true
        return "serverPie"
    }
    override fun upload(bytes: ByteArray): String {
        require(legacy && saved)
        calls.add("upload")
        return "photo"
    }
    override fun attachCommunityPhoto(recipe: String, storage: String) {
        require(recipe == "serverPie" && storage == "photo")
        calls.add("attach")
        throw IOException("Missing photo receipt")
    }
    override fun photo(path: String): ByteArray = error("unexpected download")
    override fun absent(home: ServerHome, records: JSONArray): Set<String> = error("unexpected prune")
    override fun commit(batch: JSONObject): JSONObject = error("unexpected upload")
    override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
        require(home == this.home)
        val result = JSONObject()
        return when (operation) {
            "inventory:list", "shoppingList:get" -> result.put("items", JSONArray())
            "recipes:list" -> result.put("recipes", JSONArray().apply {
                if (saved) put(JSONObject("""{"id":"serverPie","title":"${if (savedRevision == 1) "Pear pie" else "New pie"}","ingredients":[],"steps":[]}"""))
            })
            "mealPlan:list" -> result.put("entries", JSONArray())
            "expiry:list" -> result.put("outcomes", JSONArray())
            else -> error(operation)
        }
    }
    override fun community(operation: String, args: JSONObject): JSONObject {
        calls.add(operation)
        if (operation == "me") accountFailure?.let { throw it }
        if (legacy) {
            val recipe = JSONObject("""{"id":"pie","title":"Pear pie","author":{"name":"Ada","id":"baker"},
                "tags":["Dessert"],"ingredients":[{"name":"Pear","note":"MAPPING: mapping: Ripe"}],
                "photoUrl":"data:image/jpeg;base64,AAAA","steps":[{"text":"Bake"}]}""")
            return when (operation) {
                "me", "updates", "hidden" -> throw ServerIssue("missing", unknownOperation = true)
                "connection" -> JSONObject("""{"configured":true,"connected":true}""")
                "listRecipes" -> {
                    require(args.length() == 2 && args.getInt("limit") == 50 && args.getString("search") in setOf("", "Pear"))
                    JSONObject().put("recipes", JSONArray().put(recipe))
                }
                "getRecipe" -> {
                    require(args.length() == 1 && args.getString("id") == "pie")
                    recipe
                }
                else -> error("unsupported request: $operation")
            }
        }
        if (operation in setOf("recipe", "saveRecipe", "feed", "followingFeed", "updates", "applyUpdate", "dismissUpdate",
                "publication", "publicationSource", "publishReviewed"))
            require(args.getString("householdId") == home.id)
        else require(!args.has("householdId"))
        require(!args.has("clientKey") && !args.has("token") && !args.has("email"))
        val item = JSONObject("""{"id":"pie","title":"Pear pie","revision":$revision,"saved":$saved,
            "author":{"id":"cook","name":"Pat"},"viewer":{"own":false,"following":false},
            "snapshot":{"version":1,"title":"Pear pie","ingredients":[],"steps":[]}}""")
        if (operation == "feed" && args.optBoolean("pantry")) {
            require(args.getString("sort") == "new" && !args.has("cursor") && !args.has("search"))
            pantryTag = args.optString("tag")
        }
        if (operation == "recipe" || args.optBoolean("pantry"))
            item.put("pantry", JSONObject("""{"have":0,"total":1,"missing":["Pears"]}"""))
        if (saved) item.put("savedRecipeId", "serverPie")
        if (switched) active = false
        return when (operation) {
            "me" -> JSONObject().put("connected", viewer != null).put("configured", true)
                .put("me", viewer?.let { JSONObject().put("id", it).put("name", "Kim").put("moderator", moderator) })
            "modReports" -> JSONObject("""{"reports":[{"id":"r","status":"open","reason":"spam",
                "createdAt":"2026-02-01T12:00:00Z","reportCount":1}],"cursor":"next"}""")
            "modResolve" -> JSONObject().put("success", true)
            "publication" -> JSONObject().put("recipeId", args.getString("recipeId"))
                .put("snapshot", item.getJSONObject("snapshot").put("tags", JSONArray()).put("sourceUrl", "https://example.org/pie"))
                .put("service", "https://community.example.org").put("review", "a".repeat(64))
                .put("visibility", publication).put("remoteId", publication?.let { "myPie" })
            "publishReviewed" -> {
                require(args.getString("viewer") == viewer && args.getString("review") == "a".repeat(64))
                publishBody = args
                publication = args.getString("visibility")
                if (droppedReply) throw IOException("Lost receipt")
                JSONObject().put("id", "myPie").put("revision", 2)
            }
            "myRecipes" -> JSONObject().put("recipes", JSONArray().apply {
                publication?.let { put(item.put("id", "myPie").put("visibility", it)
                    .put("author", JSONObject().put("id", viewer).put("name", "Kim"))
                    .put("removed", false).put("underReview", false)) }
            })
            "unpublish" -> {
                require(args.getString("id") == "myPie" && args.getString("viewer") == viewer)
                publication = "private"
                JSONObject().put("success", true)
            }
            "tags" -> JSONObject("""{"tags":[{"tag":"Pie","count":1}]}""")
            "hidden" -> JSONObject("""{"recipes":[],"authors":[]}""")
            "feed", "followingFeed" -> JSONObject().put("available", true).put("recipes", JSONArray().put(item))
            "recipe" -> item
            "updates" -> JSONObject().put("updates", JSONArray().apply {
                if (saved && revision > maxOf(savedRevision, dismissed)) put(JSONObject()
                    .put("recipeId", "serverPie").put("remoteId", "pie").put("savedRevision", savedRevision)
                    .put("latestRevision", revision).put("review", if (guarded) "b".repeat(64) else null))
            })
            "applyUpdate", "dismissUpdate" -> {
                require(args.getString("recipeId") == "serverPie")
                if (guarded) require(args.getString("review") == "b".repeat(64)) else require(!args.has("review"))
                if (operation == "applyUpdate") savedRevision = revision else dismissed = revision
                if (droppedReply) throw IOException("Lost receipt")
                JSONObject().put("success", true)
            }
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

    @Test fun v1SearchAndScopedSaveReuseReceiptAfterRestartWithoutRevivingDeletedCopies() = runBlocking {
        val api = CommunityKitchen().apply { legacy = true }
        val status = api.route.account()
        assertTrue(status.legacy && status.configured && status.connected && status.profile == null)
        val browser = api.route.client(app.cacheDir, status.profile, status.legacy)
        assertNull(browser.social)
        val row = browser.page(Feed(search = "  Pear ")).rows.single()
        assertEquals(listOf("Pear"), row.ingredients)
        assertEquals("", row.photo)
        assertEquals(row, browser.page(Feed(tag = "dessert")).rows.single())
        assertTrue(browser.page(Feed(author = "other")).rows.isEmpty())
        assertTrue(browser.visiblePage(Feed(), null, emptySet(), setOf("baker"), emptySet()).rows.isEmpty())
        assertTrue(browser.page(Feed(), "old").rows.isEmpty())
        assertTrue(api.route.updates().isEmpty())
        val report = ReportTarget(api.route.origin, row).mail(ReportReason.Other, "Review")
        assertFalse(report.contains(api.route.origin) || report.contains("/api/v2"))
        val detail = browser.detail(row.id)
        val rules = Placement(app.assets)
        val local = KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            api.route.save(db, rules, detail.copy(recipe = detail.recipe.copy(notes = "Private")))
        }
        val draft = requireNotNull(api.legacyDraft)
        assertFalse(draft.toString().contains("Private"))
        assertEquals("Ripe", draft.getJSONArray("ingredients").getJSONObject(0).getString("note"))
        KitchenStore(app, api.key).use { db ->
            assertEquals(local, api.route.save(db, rules, detail))
            assertEquals(local, db.communityLinks()[api.route.origin to row.id])
            assertEquals("Ada", db.recipes().single().communityAuthor)
            db.deleteRecipe(db.recipes().single())
            assertTrue(runCatching { api.route.save(db, rules, detail) }.exceptionOrNull() is CommunityProblem)
            assertTrue(db.recipes().isEmpty())
        }
        assertEquals(1, api.calls.count { it == "create" })
    }

    @Test fun unconfirmedLegacyCopyRequiresExplicitMatchingRetryAcrossRestart() = runBlocking {
        val api = CommunityKitchen().apply { legacy = true; droppedReply = true }
        val detail = api.route.client(app.cacheDir, null, true).detail("pie")
        val rules = Placement(app.assets)
        val attempt = KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            (runCatching { api.route.save(db, rules, detail) }.exceptionOrNull() as UnconfirmedCopy).attempt
        }
        KitchenStore(app, api.key).use { db ->
            for (stale in listOf(null, "pending:wrong")) {
                val result = runCatching { api.route.save(db, rules, detail, stale) }.exceptionOrNull()
                assertEquals(attempt, (result as UnconfirmedCopy).attempt)
            }
            assertEquals(1, api.calls.count { it == "create" })
            api.active = false
            assertTrue(runCatching { api.route.save(db, rules, detail, attempt) }.exceptionOrNull() is CommunityProblem)
            api.active = true
            api.droppedReply = false
            api.route.save(db, rules, detail, attempt)
            assertEquals(2, api.calls.count { it == "create" })
            assertEquals(1, db.recipes().size)
        }
    }

    @Test fun missingPhotoResponseKeepsRecipeReceiptAndNeverRepeatsUpload() = runBlocking {
        val api = CommunityKitchen().apply { legacy = true }
        val detail = api.route.client(app.cacheDir, null, true).detail("pie").copy(image = byteArrayOf(1))
        val rules = Placement(app.assets)
        KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            val failure = runCatching { api.route.save(db, rules, detail) }.exceptionOrNull()
            assertTrue((failure as CommunityProblem).reason.contains("photo"))
        }
        KitchenStore(app, api.key).use { db ->
            val id = api.route.save(db, rules, detail)
            assertEquals(id, db.recipes().single().id)
        }
        assertEquals(listOf("create", "upload", "attach"), api.calls.filter { it != "getRecipe" })
    }

    @Test fun noDowngradeForPermissionOrTransportErrors() = runBlocking {
        val api = CommunityKitchen()
        for (error in listOf(ServerIssue("Permission denied"), IOException(), ServerSessionEnded())) {
            api.accountFailure = error
            assertEquals(error.javaClass, runCatching { api.route.account() }.exceptionOrNull()?.javaClass)
        }
        assertEquals(listOf("me", "me", "me"), api.calls)
    }

    @Test fun moderatorStatusAndOwnerAreCheckedBeforeQueueAndResolution() = runBlocking {
        val api = CommunityKitchen()
        val owner = Publisher(api.route.origin, "tester")
        assertTrue(runCatching { api.route.moderatorReports(owner) }.isFailure)
        assertFalse("modReports" in api.calls)
        api.moderator = true
        val page = api.route.moderatorReports(owner)
        assertEquals("next", page.cursor)
        val row = page.reports.single()
        assertTrue(runCatching { api.route.resolveReport(owner, row, ModeratorAction.RemoveTip) }.isFailure)
        api.viewer = "other"
        assertTrue(runCatching { api.route.resolveReport(owner, row, ModeratorAction.Dismiss) }.isFailure)
        api.viewer = "tester"
        api.route.resolveReport(owner, row, ModeratorAction.Dismiss)
        assertEquals(1, api.calls.count { it == "modResolve" })
    }

    @Test fun serverSharingChecksOwnerKitchenAndRecipeAndDoesNotReplayAfterLostReceipt() = runBlocking {
        val api = CommunityKitchen()
        val recipe = Recipe(title = "Pear pie", sourceURL = "https://example.org/pie", notes = "Secret")
        val draft = ShareDraft(ShareSource(api.key.database, recipe.id), recipe, ShareVisibility.Unlisted, false, false, false)
        val review = api.route.publication("serverPie", recipe, "tester")
        assertTrue(review.matches)
        assertFalse(api.route.publication("serverPie", recipe.copy(title = "Edited"), "tester").matches)
        suspend fun publish(current: Boolean = true) = api.route.publish(review, draft, { error("No photo") }, { current })
        assertTrue(runCatching { publish(false) }.isFailure)
        api.viewer = "other"
        assertTrue(runCatching { publish() }.isFailure)
        api.viewer = "tester"
        api.active = false
        assertTrue(runCatching { publish() }.isFailure)
        assertNull(api.publishBody)
        api.active = true
        api.droppedReply = true
        assertTrue(runCatching { publish() }.exceptionOrNull() is IOException)
        assertEquals("myPie", api.route.mine("tester", null).rows.single().listing.id)
        assertEquals(1, api.calls.count { it == "publishReviewed" })
        assertFalse(requireNotNull(api.publishBody).toString().contains("Secret"))
        assertFalse(requireNotNull(api.publishBody).getBoolean("includeUrl"))
        api.route.remove("tester", "myPie")
        assertTrue(api.route.mine("tester", null).rows.isEmpty())
    }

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

    @Test fun updatesMatchLocalCopiesByKitchenAndServerIdAndRespectFilters() {
        val api = CommunityKitchen()
        val config = CommunityConfig(app, newId())
        val first = Recipe(title = "B")
        val second = Recipe(title = "A")
        val state = KitchenState(selected = api.key.database, recipes = listOf(first, second),
            serverRecipes = mapOf("one" to first.id, "two" to second.id))
        val offers = listOf(ServerOffer("one", "pie", 1, 3, null), ServerOffer("two", "pie", 2, 3, null),
            ServerOffer("missing", "bread", 1, 2, null))
        val status = UpdateStatus(api.key.database, api.route.origin, offers = offers)
        assertTrue(status.pending(state, config).isEmpty())
        config.accept(api.route.origin)
        config.hide(false, "pie", "Direct only")
        assertEquals(listOf(second, first), status.pending(state, config).map { it.recipe })
        assertTrue(status.pending(state.copy(selected = "local"), config).isEmpty())
        config.hide(false, "pie", "Server only", api.route.origin)
        assertTrue(status.pending(state, config).isEmpty())
    }

    @Test fun reviewedChangesKeepPrivateEditsAndRecoverAfterServerCommit() = runBlocking {
        val api = CommunityKitchen().apply { saved = true }
        val rules = Placement(app.assets)
        KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            val recipe = db.recipes().single().copy(notes = "Family", favorited = true, caloriesKcal = 342.0)
            db.saveRecipe(recipe)
            val copy = CommunityCopy(api.route.origin, "pie", 1, recipe.id)
            val update = CopyUpdate(db.scopeId, copy, 2, recipe, api.route.updates().single())
            api.droppedReply = true
            assertNotNull(api.route.resolve(db, rules, update, true))
            assertTrue(api.route.updates().isEmpty())
            val after = db.recipes().single()
            assertEquals("New pie", after.title)
            assertEquals(recipe.notes, after.notes)
            assertEquals(recipe.caloriesKcal, after.caloriesKcal)
            assertTrue(after.favorited)
            assertEquals(recipe.id, after.id)
            assertTrue(runCatching { api.route.resolve(db, rules, update, true) }.isFailure)
            assertEquals(1, api.calls.count { it == "applyUpdate" })
        }
    }

    @Test fun staleOffersUnsentChangesAndDeletedRecipesNeverTriggerReplacement() = runBlocking {
        val api = CommunityKitchen().apply { saved = true; guarded = false }
        val rules = Placement(app.assets)
        KitchenStore(app, api.key).use { db ->
            ServerMirror(api, api.home).refresh(db, rules)
            val recipe = db.recipes().single()
            val copy = CommunityCopy(api.route.origin, "pie", 1, recipe.id)
            val update = CopyUpdate(db.scopeId, copy, 2, recipe, api.route.updates().single())
            api.revision++
            assertTrue(runCatching { api.route.resolve(db, rules, update, false) }.isFailure)
            assertEquals(0, api.dismissed)
            val next = update.copy(latest = 3, offer = api.route.updates().single())
            val draft = recipe.copy(title = "Pending change")
            db.saveRecipe(draft)
            assertTrue(runCatching { api.route.resolve(db, rules, next.copy(recipe = draft), true) }.isFailure)
            assertEquals(draft, db.recipes().single())
            assertNull(api.route.resolve(db, rules, next.copy(recipe = draft), false))
            assertTrue(api.route.updates().isEmpty())
            api.revision++
            db.deleteRecipe(draft)
            val removed = next.copy(recipe = draft, latest = 4, offer = api.route.updates().single())
            assertTrue(runCatching { api.route.resolve(db, rules, removed, true) }.isFailure)
            assertTrue(db.recipes().isEmpty())
            assertFalse("applyUpdate" in api.calls)
        }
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
