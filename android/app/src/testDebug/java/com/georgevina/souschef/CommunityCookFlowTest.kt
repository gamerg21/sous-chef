package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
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
@Config(sdk = [34], qualifiers = "w390dp-h844dp-mdpi")
class CommunityCookFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val likes = CompletableDeferred<Boolean>()
    private val feeds = CopyOnWriteArrayList<String>()
    private var missing = false
    private var following = false
    private var liked = false
    private var viewer by mutableStateOf<String?>("member")

    private fun show(server: CommunityKitchen? = null, scale: Float = 1f) {
        val app = ui.activity.application
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        fun recipe() = JSONObject("""{"id":"jam","revision":1,"title":"Pear jam","author":{"id":"ada","name":"Ada"},
            "totalTimeMinutes":90,"rating":4.5,"likeCount":${if (liked) 7 else 6},"liked":$liked,
            "snapshot":{"version":1,"title":"Pear jam","ingredients":[{"name":"Pears"}],"steps":[{"text":"Simmer."}]},
            "viewer":{"following":$following,"own":false,"liked":$liked}}""")
        ui.setContent {
            val client = remember(viewer) {
                val social = viewer?.let { id -> CommunitySocial(id) { path, args ->
                    when (path) {
                        "v2/like" -> {
                            if (!likes.await()) throw CommunityProblem("Like failed")
                            liked = args.getBoolean("liked")
                            JSONObject().put("liked", liked).put("likeCount", if (liked) 7 else 6)
                        }
                        "v2/follow" -> {
                            following = args.getBoolean("following")
                            JSONObject().put("following", following).put("followerCount", if (following) 23 else 22)
                        }
                        else -> error("Unexpected write")
                    }
                } }
                server?.route?.client(app.cacheDir, null) ?: CommunityClient(COMMUNITY, app.cacheDir, social) { url ->
                    when (url.pathSegments.last()) {
                        "tags" -> JSONObject("""{"tags":[{"tag":"Summer","count":1}]}""")
                        "recipes" -> {
                            feeds.add(url.query.orEmpty())
                            JSONObject().put("recipes", org.json.JSONArray().put(recipe()))
                        }
                        "jam" -> recipe()
                        "ada" -> {
                            if (missing) throw MissingJsonEndpoint()
                            JSONObject("""{"id":"ada","name":"Ada","bio":"Small batches from the orchard.",
                                "recipeCount":1,"followerCount":${if (following) 23 else 22},"followingCount":8,
                                "viewer":{"following":$following,"own":false}}""")
                        }
                        else -> error("Unexpected read")
                    }
                }
            }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF006A47), secondaryContainer = Color(0xFFD8F3E3),
                    primaryContainer = Color(0xFFD8F3E3), onPrimaryContainer = Color(0xFF124630),
                    surface = Color.White, onSurface = Color(0xFF1B3025))) {
                    Surface(Modifier.fillMaxSize(), color = Color(0xFFF7F8F2)) {
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            PageTitle("Community")
                            CommunityBrowser(KitchenState(), kitchen, client, kitchen.communityConfig) {}
                        }
                    }
                }
            }
        }
    }

    private fun node(text: String, description: Boolean = false): SemanticsNodeInteraction {
        val match = if (description) hasContentDescription(text) else hasText(text)
        ui.waitUntil(8_000) { ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNode(match)
    }

    private fun tap(text: String, description: Boolean = false) {
        val target = node(text, description)
        if (!target.isDisplayed()) target.performScrollTo()
        target.performClick()
    }

    @Test fun profileKeepsFeedFiltersAndFollowStateAcrossNestedRoutes() {
        show()
        tap("Summer · 1")
        tap("Pear jam")
        tap("By Ada")
        node("22 Followers", true).assertExists()
        node("8 Following", true).assertExists()
        node("1 Recipe", true).assertExists()
        node("Pear jam").assertExists()
        val time = ui.onNodeWithText("1 hr 30 min", useUnmergedTree = true)
        val like = node("Like Pear jam", true)
        assertTrue(time.fetchSemanticsNode().boundsInRoot.right <= like.fetchSemanticsNode().boundsInRoot.left)
        tap("Follow")
        node("23 Followers", true).assertExists()
        assertEquals("limit=20&sort=new&author=ada", feeds.last())
        tap("Pear jam")
        node("Unfollow").assertExists()
        tap("Back to recipes")
        node("23 Followers", true).assertExists()
        tap("Back to recipe")
        node("Unfollow").assertExists()
        tap("Back to recipes")
        node("Summer · 1").assertIsSelected()
        assertEquals(1, feeds.count { it.contains("tag=Summer") })
    }

    @Test fun largeTextAndBlockConfirmationUnblockFromProfile() {
        show(scale = 2f)
        tap("Pear jam")
        tap("By Ada")
        node("Small batches from the orchard.").assertExists()
        tap("More about Ada", true)
        tap("Block Ada")
        tap("Cancel")
        tap("More about Ada", true)
        tap("Block Ada")
        tap("Block Ada")
        node("You blocked Ada").assertExists()
        ui.onNodeWithText("Pear jam").assertDoesNotExist()
        tap("Unblock")
        node("Small batches from the orchard.").assertExists()
        node("Pear jam").performScrollTo().assertIsDisplayed()
    }

    @Test fun signedOutActionsOfferAccountAndDismissWithoutPosting() {
        viewer = null
        show()
        tap("Like Pear jam", true)
        tap("Not now")
        tap("Pear jam")
        for (label in listOf("Follow", "I made this", "Like")) {
            tap(label)
            node("Join in with a Community account").assertExists()
            tap("Not now")
        }
        tap("By Ada")
        tap("Follow")
        tap("Continue to sign in")
        node("Community email").assertExists()
        tap("Done")
        node("22 Followers", true).assertExists()
        assertFalse(liked || following)
    }

    @Test fun serverGuestsUseTheirKitchenWebsite() {
        val server = CommunityKitchen().apply { viewer = null }
        show(server)
        tap("Like Pear pie", true)
        node("Connect on your server").assertExists()
        node(server.route.host).assertExists()
        ui.onNodeWithText("Continue to sign in").assertDoesNotExist()
        tap("OK")
        assertFalse(server.calls.any { it == "like" || it == "follow" })
    }

    @Test fun pendingLikeFollowsCardIntoDetailAndRollsBackAfterFailure() {
        show()
        node("Pear jam, by Ada, 1 hr 30 min, rated 4.5 out of 5", true).assertHasClickAction()
        tap("Like Pear jam", true)
        node("Unlike Pear jam", true).assertIsNotEnabled()
        tap("Pear jam")
        node("Unlike").assertIsNotEnabled()
        ui.runOnIdle { likes.complete(false) }
        tap("OK")
        node("Like").assertIsEnabled()
        tap("Back to recipes")
        node("Like Pear jam", true).assertIsEnabled()
    }

    @Test fun guestCanSignInAndSwitchViewersWithoutReplayingPendingChanges() {
        viewer = null
        show()
        tap("Like Pear jam", true)
        node("Join in with a Community account").assertExists()
        ui.runOnIdle { viewer = "first" }
        node("Like Pear jam", true).assertIsEnabled()
        ui.onNodeWithText("Join in with a Community account").assertDoesNotExist()
        tap("Like Pear jam", true)
        node("Unlike Pear jam", true).assertIsNotEnabled()
        ui.runOnIdle { viewer = "second" }
        node("Like Pear jam", true).assertIsEnabled()
        ui.runOnIdle { likes.complete(true) }
        ui.waitForIdle()
        assertFalse(liked)
        ui.onNodeWithText("Like failed").assertDoesNotExist()
    }

    @Test fun notFoundRetriesAndOwnCookHasNoBlockOrFollowButton() {
        viewer = "ada"
        missing = true
        show()
        tap("Pear jam")
        tap("By Ada")
        node("Cook not found").assertExists()
        missing = false
        tap("Try again")
        node("Your recipes").assertExists()
        ui.onNodeWithText("Follow").assertDoesNotExist()
        ui.onNodeWithContentDescription("More about Ada").assertDoesNotExist()
    }
}
