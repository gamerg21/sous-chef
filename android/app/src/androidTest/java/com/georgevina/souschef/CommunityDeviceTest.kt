package com.georgevina.souschef

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// Uses a random test-only file and key. No access to the user's credentials
// or kitchens, and no live Community endpoint.
@RunWith(AndroidJUnit4::class)
class CommunityDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val origin = "https://android-test.convex.site"

    @Test fun privateStockReordersTwoPublicPagesOfflineAfterReopen() = runBlocking {
        val key = HouseholdKey(newId(), newId(), "SousChefAndroidTest", true, "development")
        check(!app.getDatabasePath(key.database).exists())
        var reads = 0
        val browser = CommunityClient(origin, app.cacheDir) { url ->
            check(url.encodedPath == "/api/v2/recipes")
            check(url.queryParameterNames.all { it in setOf("limit", "cursor", "sort", "tag") })
            check(url.queryParameter("tag") == "dinner" && url.queryParameter("limit") == "50")
            val first = ++reads == 1
            val names = if (first) listOf("Tomatoes", "Cream") else listOf("Tomatoes", "Salt")
            val row = JSONObject("""{"id":"r$reads","revision":1,"title":"Soup $reads","author":{"id":"cook","name":"Ada"}}""")
                .put("ingredientNames", org.json.JSONArray(names))
            JSONObject().put("recipes", org.json.JSONArray().put(row)).apply {
                if (first) put("cursor", "more")
            }
        }
        try {
            val rows = browser.page(Feed(sort = "pantry", tag = "dinner")).rows
            KitchenStore(app, key).use { store ->
                store.save(Food(name = "  tomatoes "))
                store.save(Food(name = "Salt"))
                store.save(Food(name = "Cream", shopping = true))
                store.save(Food(name = "Private pantry item"))
                val ranked = CommunityPantry.rank(rows, store.items())
                assertEquals("r2", ranked.first().id)
                assertEquals("Missing Cream", ranked.last().pantry?.missingText(3))
            }
            KitchenStore(app, key).use { store ->
                store.save(Food(name = "Cream", place = Place.Fridge))
                val ranked = CommunityPantry.rank(rows, store.items())
                assertEquals("r1", ranked.first().id)
                assertTrue(ranked.all { it.pantry?.ready == true })
                assertEquals(2, reads)
            }
        } finally {
            app.deleteDatabase(key.database)
        }
    }

    @Test fun filterSkipsHiddenPageAndDeliversNextRecipe() = runBlocking {
        var calls = 0
        val client = CommunityClient(origin, app.cacheDir) { url ->
            calls++
            val first = url.queryParameter("cursor") == null
            val title = if (first) CommunityContent.terms.first().uppercase() else "Shiitake soup"
            JSONObject("""{"recipes":[{"id":"recipe-$calls","revision":1,"author":{"id":"cook","name":"Chef"},
                "title":"$title"}]}""").apply { if (first) put("cursor", "more") }
        }
        val page = client.visiblePage(Feed(), null, emptySet(), emptySet(), emptySet())
        assertEquals(2, calls)
        assertEquals("Shiitake soup", page.rows.single().title)
        assertNull(page.cursor)
    }

    @Test fun protectedSessionSurvivesReopenAndIsRemovedOnSignOut() {
        val alias = "community-test-" + newId()
        val vault = CommunityVault(app, alias)
        try {
            val token = newId().replace("-", "").lowercase().repeat(2)
            vault.save(CommunityConnection(origin, token, PublicCook("cook", "Fixture cook"), false))
            val bytes = File(app.noBackupFilesDir, alias).readBytes()
            assertFalse(bytes.toString(Charsets.ISO_8859_1).contains(token))
            val restored = requireNotNull(CommunityVault(app, alias).load())
            assertTrue(restored.token == token)
            assertEquals("Fixture cook", restored.profile.name)
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            File(app.noBackupFilesDir, alias).writeBytes(bytes)
            assertTrue(runCatching { vault.load() }.isFailure)
        } finally { vault.clear() }
        assertNull(vault.load())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
    }

    // A fresh synthetic CloudKit cache, never the selected kitchen. The
    // fixture author changes the recipe on each revisions request.
    private suspend fun savedCopyFlow(config: CommunityConfig, wire: CommunityTransport,
                                      first: PublishedRecipe) = coroutineScope {
        val guest = HouseholdKey(newId(), newId(), "SousChefAndroidTest", true, "development")
        check(!app.getDatabasePath(guest.database).exists())
        val client = CommunityClient(origin, app.cacheDir, publicTransport = wire) { url ->
            val reply = wire.send(okhttp3.Request.Builder().url(url).build())
            check(reply.status == 200)
            reply.data
        }
        config.accept(origin)
        val id = first.listing.id
        try {
            val saved = KitchenStore(app, guest).use { db ->
                val local = db.copyPublication(first)
                val copy = db.recipes().single { it.id == local }
                val edited = copy.copy(title = "Personal jam", favorited = true, notes = "DO_NOT_SHARE",
                    lastCookedAt = 123L, caloriesKcal = 80.0,
                    ingredients = listOf(copy.ingredients.single().copy(mappingLabel = "DO_NOT_SHARE")))
                db.saveRecipe(edited)
                edited
            }
            assertEquals(1, client.countSave(id, config))
            assertEquals(1, client.countSave(id, config))
            KitchenStore(app, guest).use { db ->
                fun read() = KitchenState(selected = guest.database, recipes = db.recipes(), copies = db.communityCopies())
                var state = read()
                val updates = CommunityUpdates(this, config, { state }, { client }) { update, detail, done ->
                    db.resolveUpdate(update, detail)
                    state = read()
                    done(true)
                }
                suspend fun ready() = withTimeout(10000) {
                    updates.changes.first { !it.checking && it.working == null }
                }
                updates.check(now = 0)
                val skipped = ready().pending(state, config).single()
                assertEquals(2, skipped.latest)
                updates.resolve(skipped, replace = false)
                assertTrue(ready().pending(state, config).isEmpty())
                assertEquals(saved, state.recipes.single())
                assertEquals(2, state.copies.values.single().dismissed)
                updates.check(now = 899999)
                assertTrue(ready().pending(state, config).isEmpty())
                updates.check(now = 900000)
                val newer = ready().pending(state, config).single()
                assertEquals(3, newer.latest)
                updates.resolve(newer, replace = true)
                assertTrue(ready().pending(state, config).isEmpty())
            }
            KitchenStore(app, guest).use { db ->
                val copy = db.recipes().single()
                assertEquals(saved.id, copy.id)
                assertEquals("Spiced pear jam", copy.title)
                assertEquals(saved.notes, copy.notes)
                assertEquals(saved.lastCookedAt, copy.lastCookedAt)
                assertEquals(saved.caloriesKcal, copy.caloriesKcal)
                assertTrue(copy.favorited)
                assertEquals("DO_NOT_SHARE", copy.ingredients.last().mappingLabel)
                assertEquals("Ginger", copy.ingredients.first().name)
                assertEquals(3, db.communityCopies().values.single().revision)
                assertEquals(0, db.communityCopies().values.single().dismissed)
            }
        } finally { app.deleteDatabase(guest.database) }
        assertFalse(app.getDatabasePath(guest.database).exists())
    }

    @Test fun isolatedAppleSessionReopensIosPublicationsAndRevokesBothClients() = runBlocking {
        val port = InstrumentationRegistry.getArguments().getString("appleFixture")?.toIntOrNull()
        assumeTrue(port != null)
        val alias = "community-apple-test-" + newId()
        val config = CommunityConfig(app, alias)
        config.select(origin)
        val vault = CommunityVault(app, alias)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val wire = fixtureWire(requireNotNull(port))
        suspend fun CommunityAccount.ready() = withTimeout(15000) { state.first { !it.busy } }
        try {
            val account = CommunityAccount(config, vault, scope, wire)
            assertNull(account.ready().profile)
            account.beginApple(origin)
            val pending = requireNotNull(account.ready().apple)
            val url = requireNotNull(pending.launchOnce())
            assertNull(pending.launchOnce())
            val request = okhttp3.Request.Builder().url("$origin/fixture/authorize")
                .post(JSONObject().put("url", url.toString()).toString().toRequestBody()).build()
            val result = wire.send(request).data.getString("callback")
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(result))
                .setPackage(app.packageName).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            val info = app.packageManager.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            assertEquals(MainActivity::class.java.name, info.single().activityInfo.name)
            assertTrue(account.returnFromApple(requireNotNull(AppleCommunity.callback(intent))))
            assertFalse(account.returnFromApple(result))
            val signedIn = account.ready()
            assertEquals("Orchard", signedIn.profile?.name)
            val recipe = account.myRecipes(requireNotNull(signedIn.publisher), null).rows.single()
            assertEquals("Pear jam", recipe.listing.title)
            assertEquals("Unlisted", recipe.status)
            val reopened = CommunityAccount(config, CommunityVault(app, alias), scope, wire)
            assertEquals(signedIn.publisher, reopened.ready().publisher)
            reopened.refresh(origin)
            assertEquals("Orchard", reopened.ready().profile?.name)
            reopened.delete(origin)
            assertNull(reopened.ready().profile)
            assertNull(vault.load())
        } finally {
            scope.cancel()
            vault.clear()
            app.deleteSharedPreferences(alias)
        }
    }

    @Test fun isolatedPasswordSessionAndProfile() = runBlocking {
        val port = InstrumentationRegistry.getArguments().getString("accountFixture")?.toIntOrNull()
        assumeTrue(port != null)
        val alias = "community-test-" + newId()
        val config = CommunityConfig(app, alias)
        config.select(origin)
        val vault = CommunityVault(app, alias)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val wire = fixtureWire(requireNotNull(port))
        suspend fun CommunityAccount.ready() = withTimeout(15000) {
            state.first { !it.busy }.also { if (it.profile == null && it.message != null)
                check(it.message!!.startsWith("Community account deleted")) { it.message!! } }
        }
        val pass = newId()
        val email = "fixture@example.invalid"
        try {
            val account = CommunityAccount(config, vault, scope, wire)
            assertNull(account.ready().profile)
            account.signIn(origin, email, pass, "Fixture")
            assertEquals("Fixture", account.ready().profile?.name)
            account.edit(origin, "Baker", "Bread")
            assertEquals("Bread", account.ready().profile?.bio)
            val reopened = CommunityAccount(config, CommunityVault(app, alias), scope, wire)
            assertEquals("Baker", reopened.ready().profile?.name)
            reopened.refresh(origin)
            assertEquals("Bread", reopened.ready().profile?.bio)
            reopened.signOut(origin)
            assertNull(reopened.ready().profile)
            assertNull(vault.load())
            reopened.signIn(origin, email, pass, null)
            assertEquals("Baker", reopened.ready().profile?.name)
            val viewer = requireNotNull(reopened.ready().profile).id
            val social = CommunitySocial(viewer) { path, body -> reopened.post(origin, viewer, path, body) }
            val client = CommunityClient(origin, app.cacheDir, social) { reopened.read(origin, it) }
            val listing = client.visiblePage(Feed(), null, emptySet(), emptySet(), emptySet()).rows.single()
            assertEquals("Pear jam", listing.title)
            val actions = CommunityReactions(social, this)
            val before = client.cook(listing.author.id)
            assertEquals("Orchard", before.name)
            assertFalse(before.followed)
            assertEquals(1, before.recipes)
            assertEquals(0, before.followers)
            assertEquals(0, before.follows)
            assertEquals(listing.id, client.page(Feed(author = before.id)).rows.single().id)
            val follow = requireNotNull(actions.follow(before, fromProfile = true))
            assertTrue(actions.profile(before).followed)
            assertEquals(1, actions.profile(before).followers)
            assertNull(actions.follow(before, fromProfile = true))
            follow.join()
            assertNull(actions.notice)
            val cook = client.cook(before.id)
            assertTrue(cook.followed)
            assertEquals(1, cook.followers)
            assertEquals(listing.id, client.page(Feed("following")).rows.single().id)
            val like = requireNotNull(actions.like(listing))
            assertEquals(1, actions.listing(listing).likes)
            assertNull(actions.like(listing))
            like.join()
            assertNull(actions.notice)
            val detail = client.detail(listing.id)
            assertTrue(detail.listing.liked)
            assertTrue(requireNotNull(detail.viewer).following)
            val made = social.rate(detail, Made(4, "Add ginger"))
            assertEquals(1, made.listing.made)
            assertEquals("Add ginger", client.tips(listing.id).tips.single().text)
            social.rate(made, Made(5, "Add cinnamon"))
            val edited = client.detail(listing.id)
            assertEquals(Made(5, "Add cinnamon"), edited.viewer?.made)
            assertEquals(1, edited.listing.made)
            assertEquals("Add cinnamon", edited.tips.single().text)
            // A different, signed-out installation reports the synthetic tip.
            val guestAlias = "guest-" + newId()
            try {
                val preferences = CommunityConfig(app, guestAlias)
                preferences.select(origin)
                preferences.accept(origin)
                val guest = CommunityAccount(preferences, CommunityVault(app, guestAlias), scope, wire)
                assertNull(guest.ready().profile)
                val tip = edited.tips.single()
                val report = ReportTarget(origin, listing, tip)
                repeat(2) {
                    assertEquals(ReportOutcome.Received, guest.report(report, null, ReportReason.Spam, "Duplicate tip"))
                }
                assertEquals(setOf(tip.id), CommunityConfig(app, guestAlias).reportedTips(origin))
                assertTrue(preferences.hidden(false).isEmpty())
                assertTrue(config.reportedTips(origin).isEmpty())
            } finally { app.deleteSharedPreferences(guestAlias) }
            assertEquals(0, social.rate(edited, null).listing.made)
            requireNotNull(actions.like(detail.listing)).join()
            assertFalse(actions.listing(listing).liked)
            requireNotNull(actions.follow(cook, fromProfile = false)).join()
            assertFalse(actions.profile(cook).followed)
            assertEquals(0, client.cook(before.id).followers)
            assertNull(actions.notice)
            assertTrue(client.page(Feed("following")).rows.isEmpty())
            savedCopyFlow(config, wire, detail)
            val report = ReportTarget(origin, listing)
            assertEquals(ReportOutcome.Received, reopened.report(report, viewer, ReportReason.Copyright, "Fixture only"))
            assertEquals(listing.title, CommunityConfig(app, alias).hidden(false)[listing.id])
            config.hide(false, listing.id, null)
            assertTrue(config.hidden(false).isEmpty())
            val owner = requireNotNull(reopened.ready().publisher)
            assertTrue(runCatching { reopened.moderatorReports(owner) }.exceptionOrNull() is IllegalArgumentException)
            val denied = runCatching { reopened.post(origin, viewer, "v2/mod/reports", JSONObject()) }.exceptionOrNull()
            assertTrue(denied is CommunityProblem && denied.reason == "This account can’t perform that action.")
            reopened.links.agree(owner)
            val picture = PhotoCodec.encode(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.GREEN)
            })
            val original = Recipe(title = "Fixture soup", notes = "DO_NOT_SHARE", photo = photoDigest(picture),
                ingredients = listOf(Ingredient("Pears", 2.0, note = "ripe", mappingLabel = "DO_NOT_SHARE")),
                steps = listOf(RecipeStep("Simmer.")), sourceURL = "https://example.invalid/DO_NOT_SHARE")
            val source = ShareSource("fixture", original.id)
            val draft = ShareDraft(source, original, ShareVisibility.Unlisted, true, false, false)
            reopened.publish(owner, "share", draft, { picture }) { true }
            assertNull(reopened.ready().message)
            val receipt = requireNotNull(reopened.links.lookup(owner, source))
            assertEquals(1, receipt.revision)
            val unlisted = reopened.myRecipes(owner, null).rows.single()
            assertEquals("Unlisted", unlisted.status)
            assertEquals(receipt.id, unlisted.listing.id)
            assertEquals("https://example.invalid/shared/" + receipt.id, unlisted.link)
            assertFalse(client.page(Feed()).rows.any { it.id == receipt.id })
            val update = draft.copy(recipe = original.copy(title = "Fixture stew"), visibility = ShareVisibility.Public)
            reopened.publish(owner, "update", update, { picture }) { true }
            assertNull(reopened.ready().message)
            val published = reopened.myRecipes(owner, null).rows.single()
            assertEquals("Public", published.status)
            assertEquals("Fixture stew", published.listing.title)
            assertEquals(2, published.listing.revision)
            assertEquals(receipt.id, published.listing.id)
            assertTrue(client.page(Feed()).rows.any { it.id == receipt.id })
            reopened.unpublish(owner, "remove", receipt.id)
            assertNull(reopened.ready().message)
            assertNull(reopened.links.lookup(owner, source))
            assertTrue(reopened.myRecipes(owner, null).rows.isEmpty())
            assertFalse(client.page(Feed()).rows.any { it.id == receipt.id })
            reopened.delete(origin)
            assertNull(reopened.ready().profile)
            assertNull(vault.load())
        } finally {
            scope.cancel()
            vault.clear()
            app.deleteSharedPreferences(alias)
        }
    }
}

// Optional adb reverse to the in-memory Convex test harness. The adapter
// is present in the instrumentation APK only. Never use real accounts.
private fun fixtureWire(port: Int) = CommunityTransport { request ->
    require(request.url.host in setOf("android-test.convex.site", "android-test.convex.cloud"))
    val bytes = Buffer()
    request.body?.writeTo(bytes)
    val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
    val json = JSONObject().put("method", request.method).put("path", path).put("body", bytes.readUtf8())
        .put("authorization", request.header("Authorization"))
    Socket().use { socket ->
        socket.connect(InetSocketAddress("127.0.0.1", port), 3000)
        socket.soTimeout = 10_000
        socket.getOutputStream().write((json.toString() + "\n").toByteArray())
        val response = JSONObject(socket.getInputStream().bufferedReader().readLine())
        CommunityReply(response.getInt("status"), response.getJSONObject("data"))
    }
}

// Same fixture and production dialog as the account path. Cover taps
// without sending a fictional identity to a real browser or provider.
@RunWith(AndroidJUnit4::class)
class CommunityAppleUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun node(text: String): SemanticsNodeInteraction {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithText(text)
    }

    private fun tap(text: String) {
        val target = node(text)
        if (!target.isDisplayed()) target.performScrollTo()
        target.assertIsEnabled().performClick()
    }

    @Test fun openExistingAppleCookAndSignOut() = runBlocking {
        val port = InstrumentationRegistry.getArguments().getString("appleFixture")?.toIntOrNull()
        assumeTrue(port != null)
        val app = ui.activity.application
        val origin = "https://android-test.convex.site"
        val alias = "community-apple-ui-" + newId()
        val config = CommunityConfig(app, alias).apply { select(origin) }
        val vault = CommunityVault(app, alias)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val wire = fixtureWire(requireNotNull(port))
        suspend fun CommunityAccount.ready() = withTimeout(15_000) { state.first { !it.busy } }
        try {
            val account = CommunityAccount(config, vault, scope, wire)
            assertNull(account.ready().profile)
            val browser = CompletableDeferred<String>()
            ui.setContent {
                MaterialTheme {
                    AccountDialog(account, launchApple = { _, url -> check(browser.complete(url.toString())) }) {}
                }
            }
            tap("Sign in with Apple")
            node("Cancel Apple sign-in").assertExists()
            val url = withTimeout(10_000) { browser.await() }
            val request = okhttp3.Request.Builder().url("$origin/fixture/authorize")
                .post(JSONObject().put("url", url).toString().toRequestBody()).build()
            val callback = wire.send(request).data.getString("callback")
            assertTrue(account.returnFromApple(callback))
            node("Orchard").assertExists()
            tap("My shared recipes")
            node("Pear jam").assertExists()
            node("Unlisted").assertExists()
            tap("Close")
            // The second instance represents another signed-in device.
            val otherDevice = CommunityAccount(config, CommunityVault(app, alias), scope, wire)
            assertEquals("Orchard", otherDevice.ready().profile?.name)
            otherDevice.refresh(origin)
            assertEquals("Orchard", otherDevice.ready().profile?.name)
            tap("Sign out")
            node("Sign in with Apple").assertExists()
            assertNull(vault.load())
            otherDevice.delete(origin)
            assertNull(otherDevice.ready().profile)
        } finally {
            scope.cancel()
            vault.clear()
            app.deleteSharedPreferences(alias)
        }
    }
}
