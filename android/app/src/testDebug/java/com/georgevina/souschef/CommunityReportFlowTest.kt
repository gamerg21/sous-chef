package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.IOException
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
class CommunityReportFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val cook = PublicCook("cook", "Orchard")
    private val listing = Publication("jam", 1, cook, "Jam", "", emptyList(), listOf("Pears"),
        "", 0, 0, 0, null, null)
    private val tip = PublicTip(PublicCook("tipper", "Helper"), 5, "Add cinnamon", "tip")
    private val target = ReportTarget(COMMUNITY, listing, tip)
    private fun tap(label: String) {
        val ready = hasText(label) and isEnabled()
        ui.waitUntil(5000) { ui.onAllNodes(ready).fetchSemanticsNodes().size == 1 }
        ui.onNode(ready).performClick()
    }

    @Test fun retryKeepsReasonAndNoteAndRemovesOnlyTheReportedTip() {
        val client = CommunityClient(COMMUNITY, ui.activity.cacheDir)
        val data = PublishedRecipe(COMMUNITY, listing, Recipe(title = "Jam"), null,
            listOf(tip, tip.copy(id = "second", text = "Add ginger")))
        var calls = 0
        ui.setContent {
            MaterialTheme {
                var reported by remember { mutableStateOf(emptySet<String>()) }
                var show by remember { mutableStateOf(false) }
                androidx.compose.foundation.layout.Column {
                    CookingTips(client, data, emptyMap(), reported, {}, { show = true }, {})
                }
                if (show) ReportDialog(target, {
                    show = false
                    if (it) reported = setOf(tip.id)
                }) { reason, note ->
                    assertEquals(ReportReason.Spam, reason)
                    assertEquals("Test note", note)
                    if (++calls == 1) throw IOException()
                    ReportOutcome.Received
                }
            }
        }
        ui.onAllNodesWithText("Report tip")[0].performClick()
        ui.onNodeWithText("Send").assertIsNotEnabled()
        tap("Spam or scam")
        ui.onNode(hasSetTextAction()).performTextInput("Test note")
        tap("Send")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Couldn’t confirm", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Test note").assertExists()
        tap("Send")
        ui.onNodeWithText("Report received").assertExists()
        tap("Done")
        ui.onNodeWithText("Add cinnamon").assertDoesNotExist()
        ui.onNodeWithText("Add ginger").assertExists()
        assertEquals(2, calls)
    }

    @Test fun unsupportedServiceShowsDraftWithoutClaimingDelivery() {
        var hidden = false
        ui.setContent {
            MaterialTheme {
                ReportDialog(target.copy(tip = null), { hidden = it }) { _, _ -> ReportOutcome.Email }
            }
        }
        tap("Copyright")
        tap("Send")
        ui.onNodeWithText("Open email draft").assertExists()
        ui.onNodeWithText("Copy report").assertExists()
        ui.onNodeWithText("Report received").assertDoesNotExist()
        tap("Done")
        assertTrue(hidden)
    }

    @Test fun blockRequiresConfirmation() {
        var blocked = false
        var cancelled = false
        ui.setContent { MaterialTheme { ConfirmBlock(cook, { cancelled = true }) { blocked = true } } }
        tap("Cancel")
        assertTrue(cancelled)
        assertFalse(blocked)
        tap("Block Orchard")
        assertTrue(blocked)
    }
}
