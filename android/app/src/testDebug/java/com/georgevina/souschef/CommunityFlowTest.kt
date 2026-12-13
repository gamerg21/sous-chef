package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.test.StandardTestDispatcher
import androidx.lifecycle.ViewModelProvider
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
@OptIn(ExperimentalTestApi::class)
class CommunityFlowTest {
    // Resume effects on the Compose test clock after background reads.
    // An unconfined continuation can race dialog changes and activity disposal.
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(effectContext = StandardTestDispatcher())

    private fun tap(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        val target = ui.onNodeWithText(label)
        if (!target.isDisplayed()) target.performScrollTo()
        target.performClick()
    }

    @Test fun serverGuidelinesGateAccessAndProfileUsesCompanionSession() {
        val app = ui.activity.application
        val model = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        val api = CommunityKitchen()
        ui.setContent {
            val state by model.state.collectAsState()
            MaterialTheme { ServerCommunityScreen(state, model, api.route, { error("direct") }) { error("open") } }
        }
        ui.waitForIdle()
        assertTrue(api.calls.isEmpty())
        ui.onNodeWithText("Agree and continue").performScrollTo().performClick()
        tap("Orchard · Kim")
        tap("Close")
        tap("Following")
        tap("Pear pie")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Save recipe").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(api.calls.containsAll(listOf("me", "hidden", "followingFeed", "recipe")))
        assertFalse(model.communityConfig.accepted(model.communityConfig.origin))
    }

    @Test fun legacySearchDetailsAndEmailDraftUseOnlyAvailableControls() {
        val app = ui.activity.application
        val api = CommunityKitchen().apply { legacy = true }
        val model = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        model.communityConfig.accept(api.route.origin)
        ui.setContent {
            val state by model.state.collectAsState()
            MaterialTheme { ServerCommunityScreen(state, model, api.route, { error("direct") }) { error("open") } }
        }
        tap("Orchard · Search and save")
        tap("Close")
        ui.onNodeWithText("Trending").assertDoesNotExist()
        ui.onNodeWithText("Following").assertDoesNotExist()
        ui.onNodeWithText("Search public recipes").performTextInput("Pear")
        ui.onNodeWithContentDescription("Search community").performClick()
        tap("Pear pie")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Save recipe").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("By Ada").assertHasNoClickAction()
        ui.onNodeWithText("Missing Pear").assertExists()
        ui.onNodeWithText("Report recipe").performScrollTo().performClick()
        ui.onNodeWithText("Spam or scam").performScrollTo().performClick()
        tap("Prepare email")
        tap("Done")
        ui.waitForIdle()
        assertTrue(model.communityConfig.hidden(false, api.route.origin).containsKey("pie"))
        assertTrue(api.calls.all { it in setOf("me", "connection", "listRecipes", "getRecipe") })
    }

    @Test fun optOutLeavesRemindersOff() {
        val app = ui.activity.application
        val setup = FirstLaunch(app)
        val prefs = PantrySettings(app)
        ui.setContent {
            MaterialTheme { if (!setup.finished) Welcome(prefs, setup::complete) }
        }
        tap("Start cooking")
        tap("Continue")
        tap("Not now")
        ui.waitForIdle()
        assertTrue(FirstLaunch(app).finished)
        assertFalse(PantrySettings(app).remind)
    }

    @Test fun appleButtonOpensOnlyTheAppleSiteAndCancelLeavesEmailSignInAvailable() {
        val app = ui.activity.application
        val config = CommunityConfig(app)
        val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val store = CommunityVault(app, newId()) { key }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        val account = CommunityAccount(config, store, scope) { request ->
            assertEquals("/api/v1/apple/android/start", request.url.encodedPath)
            CommunityReply(200, JSONObject().put("state", "c".repeat(64)).put("clientId", "test.service"))
        }
        try {
            ui.setContent { MaterialTheme { AccountButton(account) } }
            ui.waitUntil(10_000) { !account.state.value.busy }
            tap("Sign in")
            tap("Sign in with Apple")
            ui.waitUntil(10_000) { ui.onAllNodesWithText("Cancel Apple sign-in").fetchSemanticsNodes().isNotEmpty() }
            val system = org.robolectric.Shadows.shadowOf(app)
            val intent = system.nextStartedActivity
            assertEquals("com.android.chrome", intent.`package`)
            val url = requireNotNull(intent.data)
            assertEquals("https", url.scheme)
            assertEquals("appleid.apple.com", url.host)
            assertEquals("/auth/authorize", url.path)
            assertEquals("test.service", url.getQueryParameter("client_id"))
            assertNull(system.nextStartedActivity)
            tap("Cancel Apple sign-in")
            assertNull(account.state.value.apple)
            ui.onNodeWithText("Community email").performScrollTo().assertIsEnabled()
            assertNull(store.load())
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); store.clear() }
    }

    @Test fun appleUnavailableKeepsTheEmailFlowAndTheGuestAccount() {
        val app = ui.activity.application
        val config = CommunityConfig(app)
        val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val store = CommunityVault(app, newId()) { key }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        val account = CommunityAccount(config, store, scope) { request ->
            assertEquals("/api/v1/apple/android/start", request.url.encodedPath)
            CommunityReply(503, JSONObject())
        }
        try {
            ui.setContent { MaterialTheme { AccountButton(account) } }
            ui.waitUntil(10_000) { !account.state.value.busy }
            tap("Sign in")
            tap("Sign in with Apple")
            val message = "This Community hasn’t enabled Sign in with Apple for Android."
            ui.waitUntil(10_000) { ui.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Community email").performScrollTo().assertIsEnabled()
            tap("Done")
            ui.onNodeWithText("Browse as a guest").assertExists()
            assertNull(store.load())
        } finally { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); store.clear() }
    }

    @Test fun accountSignupEditConfirmationAndLocalSignOut() {
        val app = ui.activity.application
        val config = CommunityConfig(app)
        val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val store = CommunityVault(app, newId()) { key }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        var deleted = false
        val account = CommunityAccount(config, store, scope) { request ->
            val data = JSONObject().put("id", "cook").put("name", "Baker").put("moderator", false)
            val json = when (request.url.encodedPath) {
                "/api/action" -> {
                    val bytes = okio.Buffer()
                    requireNotNull(request.body).writeTo(bytes)
                    val value = when (JSONObject(bytes.readUtf8()).getString("path")) {
                        "auth:signIn" -> JSONObject().put("tokens", JSONObject().put("token", "ephemeral"))
                        "hub:issueToken" -> "a".repeat(64)
                        else -> JSONObject.NULL
                    }
                    JSONObject().put("status", "success").put("value", value)
                }
                "/api/v2/me" -> data
                "/api/v2/me/profile" -> data.put("bio", "Making bread")
                "/api/v1/account/delete" -> { deleted = true; JSONObject().put("success", true) }
                else -> error("Unexpected call")
            }
            CommunityReply(200, json)
        }
        ui.setContent { MaterialTheme { AccountButton(account) } }
        tap("Sign in")
        tap("Create an account")
        ui.onNodeWithText("Display name").performTextInput("Baker")
        ui.onNodeWithText("Community email").performTextInput("baker@example.invalid")
        ui.onNodeWithText("Create Community account").assertIsNotEnabled()
        ui.onNodeWithText("Community password").performTextInput(newId())
        tap("Create Community account")
        tap("Edit profile")
        ui.onNodeWithText("About me").performTextInput("Making bread")
        tap("Save profile")
        tap("Delete Community account")
        tap("Cancel")
        assertFalse(deleted)
        ui.onNodeWithText("Making bread").assertExists()
        tap("Sign out")
        tap("Done")
        ui.waitUntil(10_000) { !account.state.value.busy }
        assertNull(store.load())
        assertNull(account.state.value.profile)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun followingLikeFailedPostRetryRatingRemovalAndOwnRecipe() {
        val app = ui.activity.application
        val model = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ui.waitUntil(10_000) { ui.waitForIdle(); !model.state.value.busy }
        var followed = false
        var liked = false
        var fail = true
        var made: JSONObject? = null
        fun recipe(own: Boolean = false): JSONObject {
            val author = if (own) "me" else "cook"
            val title = if (own) "My soup" else "Pear jam"
            return JSONObject("""{"id":"$author","revision":1,"title":"$title","author":{"id":"$author","name":"Baker"},
                "snapshot":{"title":"$title","version":1,"ingredients":[{"name":"Pears"}],"steps":[{"text":"Simmer."}]}}""")
                .put("liked", liked).put("likeCount", if (liked) 1 else 0)
                .put("viewer", JSONObject().put("following", followed).put("own", own)
                    .put("liked", liked).put("made", made))
        }
        val social = CommunitySocial("me") { path, args ->
            when (path) {
                "v2/feed/following" -> JSONObject().put("recipes", org.json.JSONArray().apply { if (followed) put(recipe()) })
                "v2/follow" -> {
                    followed = args.getBoolean("following")
                    JSONObject().put("following", followed).put("followerCount", if (followed) 1 else 0)
                }
                "v2/like" -> {
                    liked = args.getBoolean("liked")
                    JSONObject().put("liked", liked).put("likeCount", if (liked) 1 else 0)
                }
                "v2/made" -> {
                    if (fail) { fail = false; throw CommunityProblem("Try another tip") }
                    made = args
                    JSONObject().put("rating", args.getInt("rating")).put("madeCount", 1)
                }
                "v2/made/delete" -> {
                    made = null
                    JSONObject().put("madeCount", 0)
                }
                else -> error("Unexpected write")
            }
        }
        val client = CommunityClient(COMMUNITY, app.cacheDir, social) { url ->
            when (url.pathSegments.last()) {
                "recipes" -> JSONObject().put("recipes", org.json.JSONArray().put(recipe()).put(recipe(true)))
                "tags" -> JSONObject("""{"tags":[]}""")
                "tips" -> JSONObject("""{"tips":[]}""")
                "cook" -> recipe()
                "me" -> recipe(true)
                else -> error("Unexpected read")
            }
        }
        val config = CommunityConfig(app)
        ui.setContent {
            val state by model.state.collectAsState()
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    CommunityBrowser(state, model, client, config) {}
                }
            }
        }
        tap("Pear jam")
        tap("Like")
        tap("Follow")
        ui.onNodeWithText("Unlike").assertExists()
        tap("I made this")
        ui.onNodeWithText("Post rating").assertIsNotEnabled()
        val picker = ui.onNodeWithContentDescription("Your rating")
        picker.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not rated"))
        picker.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(4f)) }
        picker.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 stars out of 5"))
        ui.onNodeWithText("Share a tip (optional)").performTextInput("Ginger")
        tap("Post rating")
        ui.onNodeWithText("Try another tip").assertExists()
        ui.onNode(hasText("Ginger") and hasSetTextAction()).assertExists()
        tap("Post rating")
        ui.onNodeWithContentDescription("Rated 4 out of 5 by 1 cook").assertExists()
        ui.onNodeWithText("Edit your rating").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Your rating").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 stars out of 5"))
        ui.onNode(hasText("Ginger") and hasSetTextAction()).assertExists()
        tap("Remove my rating")
        tap("Keep rating")
        assertNotNull(made)
        tap("Remove my rating")
        tap("Remove rating")
        ui.waitForIdle()
        assertNull(made)
        tap("Back to recipes")
        tap("Following")
        tap("Pear jam")
        tap("Unfollow")
        tap("Back to recipes")
        ui.onNodeWithText("No recipes yet").assertExists()
        // Scroll the filter strip itself. The enclosing lazy feed scrolls vertically.
        ui.onNodeWithText("Following").performTouchInput { swipeRight() }
        ui.waitForIdle()
        ui.onNodeWithText("New").assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithText("New").assertIsSelected()
        tap("My soup")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Simmer.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("I made this").assertDoesNotExist()
        ui.onNodeWithText("Follow").assertDoesNotExist()
    }

    @Test fun linkedUnlistedRecipeRetriesAndReopensOfflineWithoutBypassingHiddenRecipes() {
        val app = ui.activity.application
        val model = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ui.waitUntil(10_000) { ui.waitForIdle(); !model.state.value.busy }
        val config = model.communityConfig
        config.accept(COMMUNITY)
        config.hide(false, "hidden", "Secret pie", COMMUNITY)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val client = CommunityClient(COMMUNITY, app.cacheDir) { url ->
            when (url.pathSegments.last()) {
                "recipes" -> JSONObject("""{"recipes":[]}""")
                "tags" -> JSONObject("""{"tags":[]}""")
                "Pie_42" -> {
                    if (attempts.incrementAndGet() != 2) throw IOException("Offline")
                    JSONObject("""{"id":"Pie_42","revision":1,"title":"Pear pie","author":{"id":"ada","name":"Ada"},
                        "snapshot":{"title":"Pear pie","version":1,"ingredients":[{"name":"Pears"}],
                        "steps":[{"text":"Bake."}]}}""")
                }
                else -> error("Unexpected request")
            }
        }
        val opened = mutableListOf<String>()
        fun link(id: String) = ui.runOnIdle {
            model.linkedRecipe.value = KitchenRequest(KitchenLink.Community, kitchen = model.state.value.selected, publication = id)
        }
        link("hidden")
        ui.setContent {
            val state by model.state.collectAsState()
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    CommunityBrowser(state, model, client, config) { opened.add(it) }
                }
            }
        }
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Recipe hidden").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, attempts.get())
        link("Pie_42")
        tap("Try again")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Share link").fetchSemanticsNodes().isNotEmpty() }
        link("Pie_42")
        tap("Save recipe")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Open saved copy").fetchSemanticsNodes().isNotEmpty() }
        tap("Back to recipes")
        ui.onNodeWithText("Recipe hidden").assertExists()
        tap("Back to recipes")
        link("Pie_42")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Couldn’t load Community").fetchSemanticsNodes().isNotEmpty() }
        tap("Open saved copy")
        ui.runOnIdle {
            assertEquals(3, attempts.get())
            assertEquals(2, opened.size)
            assertEquals(opened.first(), opened.last())
            assertNull(model.linkedRecipe.value)
        }
    }

    @Test fun simulatedOutageRetrySaveAndReopen() {
        val app = ui.activity.application
        val model = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        ui.waitUntil(10_000) { ui.waitForIdle(); !model.state.value.busy }
        val original = model.state.value.recipes.size
        val row = """{"id":"apple","revision":1,"title":"Orchard jam","author":{"id":"cook","name":"Baker"},
            "snapshot":{"title":"Orchard jam","version":1,"ingredients":[{"name":"Apples"}],
            "steps":[{"text":"Peel."}]}}"""
        var fail = true
        val client = CommunityClient(COMMUNITY, app.cacheDir) { url ->
            when (url.pathSegments.last()) {
                "recipes" -> {
                    if (fail) { fail = false; throw IOException("Offline") }
                    JSONObject("""{"recipes":[$row]}""")
                }
                "tags" -> JSONObject("""{"tags":[]}""")
                "apple" -> JSONObject(row)
                else -> error("Unexpected request")
            }
        }
        val config = CommunityConfig(app)
        val opened = mutableListOf<String>()
        ui.setContent {
            val state by model.state.collectAsState()
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    CommunityBrowser(state, model, client, config) { opened.add(it) }
                }
            }
        }
        tap("Try again")
        tap("Orchard jam")
        tap("Save recipe")
        tap("Open saved copy")
        ui.runOnIdle {
            assertEquals(2, opened.size)
            assertEquals(opened.first(), opened.last())
            assertEquals(original + 1, model.state.value.recipes.size)
        }
        KitchenStore(app).use { db ->
            assertEquals("Baker", db.recipes().single { it.id == opened.first() }.communityAuthor)
        }
    }
}
