package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h570dp-mdpi")
@OptIn(ExperimentalTestApi::class)
class CommunityRatingTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun oneAdjustableControlPreservesTapsKeyboardAndBounds() {
        var stars by mutableIntStateOf(0)
        var enabled by mutableStateOf(true)
        var rtl by mutableStateOf(false)
        val changes = mutableListOf<Int>()
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                MaterialTheme {
                    Box(Modifier.width(240.dp)) {
                        StarRatingPicker(stars, enabled) { changes.add(it); stars = it }
                    }
                }
            }
        }
        val picker = ui.onNodeWithContentDescription("Your rating")
        fun adjust(value: Float, expected: Boolean) {
            picker.performSemanticsAction(SemanticsActions.SetProgress) { assertEquals(expected, it(value)) }
        }
        fun range(value: Int, minimum: Int = 1) {
            picker.assertRangeInfoEquals(ProgressBarRangeInfo(value.toFloat(), minimum.toFloat()..5f, 4 - minimum))
        }
        range(0, 0)
        picker.assertHeightIsAtLeast(48.dp)
        adjust(Float.NaN, false)
        adjust(Float.POSITIVE_INFINITY, false)
        adjust(1f, true)
        range(1)
        picker.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 star out of 5"))
        adjust(0f, false)
        adjust(8f, true)
        range(5)
        adjust(5f, false)
        picker.performTouchInput { click(Offset(width * 0.3f, centerY)) }
        range(2)
        picker.performSemanticsAction(SemanticsActions.RequestFocus)
        picker.performKeyInput { pressKey(Key.DirectionRight) }
        range(3)
        ui.runOnIdle { rtl = true }
        picker.performKeyInput { pressKey(Key.DirectionLeft) }
        range(4)
        picker.performTouchInput { click(Offset(width * 0.9f, centerY)) }
        range(1)
        ui.runOnIdle { enabled = false }
        picker.assertIsNotEnabled().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        picker.performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(listOf(1, 5, 2, 3, 4, 1), changes) }
    }

    @Test fun averageUsesQuarterThresholdsAndOneSpokenSummary() {
        assertEquals(0f, starFill(4.249, 5))
        assertEquals(0.5f, starFill(4.25, 5))
        assertEquals(0.5f, starFill(4.749, 5))
        assertEquals(1f, starFill(4.75, 5))
        val listing = Publication("jam", 1, PublicCook("author", "Ada"), "Pear jam", "", emptyList(),
            emptyList(), "", 4, 3, 2, null, 4.5)
        var row by mutableStateOf(listing)
        ui.setContent { MaterialTheme { CommunityRatingSummary(row) } }
        ui.onNodeWithContentDescription("Rated 4.5 out of 5 by 2 cooks").assertIsDisplayed()
        ui.onNodeWithContentDescription("Rated 4.5 out of 5").assertDoesNotExist()
        ui.runOnIdle { row = listing.copy(made = 0, rating = null) }
        ui.onNodeWithText("No ratings yet").assertIsDisplayed()
    }

    @Test fun tipPasteKeepsWholeCharactersWithinTheApiLimit() {
        val base = "a".repeat(279)
        assertEquals(base + "🍐", limitedTip(base + "🍐 ginger"))
        assertEquals(base, limitedTip(base + "é end"))
        assertEquals(base, limitedTip(base + "👨‍🍳 end"))
        assertEquals("  Fresh mint  ", limitedTip("  Fresh mint  "))
    }
}
