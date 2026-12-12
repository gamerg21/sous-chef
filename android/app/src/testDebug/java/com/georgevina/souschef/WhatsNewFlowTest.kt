package com.georgevina.souschef

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class WhatsNewFlowTest {
    private val ui = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            // Seed the previous installation before the activity can create its ViewModel.
            val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("setup", 0)
            check(prefs.edit().putBoolean("finished", true).putString("whatsNew.seenRelease", "0.0").commit())
        }
    }).around(ui)

    private fun await(text: String) {
        try {
            ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Missing $text\n" + ui.onRoot().printToString(), e)
        }
    }

    @Test fun upgradeSurvivesRotationAndReopensInSettings() {
        ui.runOnIdle {
            val kitchen = androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java]
            org.junit.Assert.assertSame(ui.activity.application, kitchen.getApplication<android.app.Application>())
        }
        await("What’s new")
        ui.onNodeWithText("in Sous Chef 0.1").assertIsDisplayed()
        ui.onNodeWithText("Set up your household").assertDoesNotExist()
        ui.onNodeWithText("Cook with the Community").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Continue").assertIsDisplayed()
        ui.activityRule.scenario.recreate()
        await("What’s new")
        ui.onNodeWithText("Continue").performClick()
        await("What’s in your kitchen?")
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("What’s new").performScrollTo().performClick()
        await("Scan groceries offline")
        ui.onNodeWithText("Continue").performClick()
        await("Settings")
        ui.onNodeWithText("What’s new").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").performClick()
        await("What’s in your kitchen?")
    }
}
