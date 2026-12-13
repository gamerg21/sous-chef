package com.georgevina.souschef

import androidx.compose.ui.platform.ViewRootForTest
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommunityRatingDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String, node: SemanticsNodeInteraction) {
        if (InstrumentationRegistry.getArguments().getString("captureRatings") != "true") return
        val image = node.captureToImage().asAndroidBitmap()
        File(ui.activity.cacheDir, "ratings-fixture-$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun olderTipsWithoutADateStillShowNextToDatedTips() {
        val host = ui.activity
        val client = CommunityClient("https://fixture.example", host.cacheDir) { error("Unexpected request") }
        val author = PublicCook("author", "Ada")
        val listing = Publication("jam", 1, author, "Pear jam", "", emptyList(), emptyList(), "", 0, 0, 2, null, 4.5)
        val recent = System.currentTimeMillis() - 135 * 60_000L
        val tips = listOf(PublicTip(PublicCook("a", "Lee"), 5, "Add cardamom", "1", recent),
            PublicTip(PublicCook("b", "Mo"), 4, "Use ripe pears", "2"))
        val data = PublishedRecipe(client.origin, listing, Recipe(title = listing.title), null, tips)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CookingTips(client, data, emptyMap(), emptySet(), {}, {}, {})
                        }
                    }
                }
            }
        }
        val label = android.text.format.DateUtils.getRelativeTimeSpanString(recent, System.currentTimeMillis(), 60_000L)
        ui.onNodeWithText(label.toString()).assertIsDisplayed()
        ui.onNodeWithText("Add cardamom").assertIsDisplayed()
        ui.onNodeWithText("Use ripe pears").assertIsDisplayed()
        ui.onAllNodesWithText("Report tip").assertCountEquals(2)
        capture("tips", ui.onRoot())
    }

    // Exercise Android's accessibility node provider in the test dialog.
    // This never opens a kitchen or creates an account or HTTP client.
    @Test fun starsAdjustThroughAndroidAndEditAndRemoveOnlyAfterConfirmation() {
        fun picker(expected: Int, action: Int? = null, args: Bundle? = null) {
            val node = ui.onNodeWithContentDescription("Your rating").fetchSemanticsNode()
            val view = (node.root as ViewRootForTest).view
            ui.runOnIdle {
                val provider = requireNotNull(view.accessibilityNodeProvider)
                val info = requireNotNull(provider.createAccessibilityNodeInfo(node.id))
                assertEquals("Your rating", info.contentDescription.toString())
                assertEquals(expected.toFloat(), info.rangeInfo.current)
                assertEquals(5f, info.rangeInfo.max)
                assertEquals(0, info.childCount)
                if (Build.VERSION.SDK_INT >= 30) {
                    val label = when (expected) {
                        0 -> "Not rated"
                        1 -> "1 star out of 5"
                        else -> "$expected stars out of 5"
                    }
                    assertEquals(label, info.stateDescription.toString())
                }
                if (action != null) {
                    assertTrue(info.actionList.any { it.id == action })
                    assertTrue(provider.performAction(node.id, action, args))
                }
            }
        }
        val calls = mutableListOf<String>()
        val first = CompletableDeferred<Unit>()
        val social = CommunitySocial("reader") { path, body ->
            calls.add(path)
            check(body.getString("id") == "jam")
            if (calls.size == 1) first.await()
            if (path == "v2/made/delete") JSONObject().put("madeCount", 2).put("rating", 4.5)
            else {
                check(path == "v2/made")
                check(body.getString("tip") == "Add ginger")
                check(body.getInt("rating") == if (calls.size == 1) 4 else 5)
                JSONObject().put("madeCount", 3).put("rating", 4.3)
            }
        }
        val listing = Publication("jam", 1, PublicCook("author", "Ada"), "Pear jam", "", emptyList(),
            emptyList(), "", 0, 0, 2, null, 4.5)
        var data by mutableStateOf(PublishedRecipe("https://fixture.example", listing, Recipe(title = listing.title),
            null, emptyList(), RecipeViewer(false, false, null)))
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            androidx.compose.material3.Text(listing.title, style = MaterialTheme.typography.headlineMedium)
                            CommunityRatingSummary(data.listing)
                            RatingCard(social, data) { data = it }
                        }
                    }
                }
            }
        }
        ui.onNodeWithContentDescription("Rated 4.5 out of 5 by 2 cooks").assertIsDisplayed()
        capture("average", ui.onRoot())
        ui.onNodeWithText("I made this").performClick()
        ui.onNodeWithText("Post rating").assertIsNotEnabled()
        picker(0, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        picker(1, AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
            Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 5f) })
        picker(5, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        picker(4)
        ui.onNodeWithText("Really good").assertIsDisplayed()
        capture("picker", ui.onNode(isDialog()))
        ui.onNodeWithText("Share a tip (optional)").performTextInput("Add ginger")
        ui.onNodeWithText("Post rating").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Your rating").assertIsNotEnabled()
        ui.onNodeWithText("Post rating").assertIsNotEnabled()
        ui.runOnIdle { assertEquals(listOf("v2/made"), calls); first.complete(Unit) }
        ui.onNodeWithText("Edit your rating").performClick()
        picker(4)
        ui.onNodeWithContentDescription("Your rating").performTouchInput {
            click(Offset(centerX + 96.dp.toPx(), centerY))
        }
        picker(5)
        ui.onNodeWithText("Loved it").assertIsDisplayed()
        ui.onNodeWithText("Save rating").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(Made(5, "Add ginger"), data.viewer?.made) }
        ui.onNodeWithText("Edit your rating").performClick()
        ui.onNodeWithText("Remove my rating").performScrollTo().performClick()
        ui.onNodeWithText("Your rating and tip for Pear jam will be removed from Community.").assertIsDisplayed()
        ui.onNodeWithText("Keep rating").performClick()
        ui.runOnIdle { assertEquals(2, calls.size) }
        ui.onNodeWithText("Remove my rating").performScrollTo().performClick()
        ui.onNodeWithText("Remove rating").performClick()
        ui.onNodeWithText("I made this").assertIsDisplayed()
        ui.runOnIdle {
            assertNull(data.viewer?.made)
            assertEquals(listOf("v2/made", "v2/made", "v2/made/delete"), calls)
        }
    }
}
