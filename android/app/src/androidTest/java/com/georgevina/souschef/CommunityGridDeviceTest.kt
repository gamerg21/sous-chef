package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommunityGridDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun await(label: String) = ui.waitUntil(10_000) {
        ui.waitForIdle()
        ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureGrid") != "true") return
        val image = ui.onRoot().captureToImage().asAndroidBitmap()
        File(ui.activity.cacheDir, "grid-$name.png").outputStream().use {
            check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun rankOfflineCheckGuestHeartAndSaveOneCopyAtLargeText() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val herb = Food(name = "Basil")
            KitchenStore(app, key).use { db ->
                db.save(Food(name = "Tomatoes"))
                db.save(herb)
            }
            val feeds = CopyOnWriteArrayList<String>()
            val soup = """{"id":"soup","revision":1,"title":"Roasted tomato soup","author":{"id":"sam","name":"Sam"},
            "totalTimeMinutes":35,"rating":4.5,"ingredientNames":["Tomatoes","Cream"],"likeCount":3,
            "snapshot":{"version":1,"title":"Roasted tomato soup","totalTimeMinutes":35,"servings":2,
            "ingredients":[{"name":"Tomatoes","quantity":3,"note":"Roasted"},{"name":"Cream","unit":"cup","quantity":1}],
            "steps":[{"text":"Blend."}]}}"""
            val salad = """{"id":"salad","revision":1,"title":"Tomato and basil salad","author":{"id":"bea","name":"Bea"},
            "totalTimeMinutes":10,"ingredientNames":["Tomatoes","Basil"],"likeCount":7}"""
            val client = CommunityClient(COMMUNITY, app.noBackupFilesDir) { url ->
                when (url.pathSegments.last()) {
                    "tags" -> JSONObject("""{"tags":[{"tag":"Dinner","count":2}]}""")
                    "recipes" -> {
                        feeds.add(url.query.orEmpty())
                        JSONObject("""{"recipes":[$soup,$salad]}""")
                    }
                    "soup" -> JSONObject(soup)
                    else -> error("Unexpected request")
                }
            }
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models) }
            var scale by mutableFloatStateOf(1f)
            var visible by mutableStateOf(true)
            val opened = CopyOnWriteArrayList<String>()
            try {
                ui.setContent {
                    val state by kitchen.state.collectAsState()
                    if (visible && state.placement != null) CompositionLocalProvider(
                        LocalContext provides context,
                        LocalDensity provides Density(LocalDensity.current.density, scale)
                    ) {
                        MaterialTheme(colorScheme = kitchenColors()) {
                            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                                Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
                                    PageTitle("Community")
                                    CommunityBrowser(state, kitchen, client, kitchen.communityConfig) { opened.add(it) }
                                }
                            }
                        }
                    }
                }
                await("From your pantry")
                ui.onNodeWithText("From your pantry").performScrollTo().performClick()
                await("Missing Cream")
                val left = ui.onNodeWithText("Tomato and basil salad")
                val right = ui.onNodeWithText("Roasted tomato soup")
                val first = left.fetchSemanticsNode().boundsInRoot
                val second = right.fetchSemanticsNode().boundsInRoot
                val viewport = ui.onRoot().fetchSemanticsNode().boundsInRoot.width
                val columns = first.left < second.left
                if (columns) assertTrue(first.right <= second.left) else assertTrue(first.bottom <= second.top)
                right.assert(hasContentDescription("You have 1 of 2, Missing Cream", substring = true) and hasClickAction())
                ui.onNodeWithText("You have everything").assertIsDisplayed()
                capture("normal")
                ui.onNodeWithContentDescription("Like Roasted tomato soup").performClick()
                await("Join in with a Community account")
                ui.onNodeWithText("Not now").performClick()
                val before = feeds.size
                ui.runOnIdle { kitchen.save(herb.copy(name = "Cream")) }
                await("Missing Basil")
                assertEquals(before, feeds.size)
                assertTrue(feeds.none { it.contains("Basil") || it.contains("Cream") || it.contains("Tomatoes") })
                ui.runOnIdle { scale = 2f }
                ui.waitUntil(10_000) {
                    ui.waitForIdle()
                    val chip = ui.onNodeWithText("From your pantry").fetchSemanticsNode()
                    chip.boundsInRoot.width >= chip.size.width - 1f
                }
                right.performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("You have everything").performScrollTo().assertIsDisplayed()
                val large = right.fetchSemanticsNode().boundsInRoot
                if (viewport / host.resources.displayMetrics.density < 690f) {
                    assertTrue(large.width > viewport * 0.75f)
                    if (columns) assertTrue(large.width > first.width * 1.8f)
                }
                capture("large")
                right.performClick()
                await("Save recipe")
                capture("detail")
                ui.onNodeWithText("Save recipe").assertIsDisplayed().performClick()
                await("Open saved copy")
                capture("saved")
                ui.onNodeWithText("Open saved copy").assertIsDisplayed().performClick()
                val saved = kitchen.state.value.recipes.single()
                assertEquals(listOf(saved.id, saved.id), opened.toList())
                assertEquals("Roasted tomato soup", saved.title)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                val saved = db.recipes().single()
                assertEquals("Blend.", saved.steps.single().text)
                assertEquals(saved.id, db.communityCopies().getValue(COMMUNITY to "soup").recipe)
                assertEquals(setOf("Tomatoes", "Cream"), db.items().map { it.name }.toSet())
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
