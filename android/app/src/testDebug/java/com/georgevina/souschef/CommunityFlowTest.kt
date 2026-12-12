package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
class CommunityFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun tap(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(label).performClick()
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
