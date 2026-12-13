package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h570dp-night")
class ShortcutListTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun pinAndOpenAreSeparateAndLauncherRejectionAllowsRetry() {
        val supported = mutableStateOf(true)
        val pins = mutableListOf<KitchenFeature>()
        val opened = mutableListOf<KitchenFeature>()
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                MaterialTheme {
                    ShortcutList(true, supported.value, { pins.add(it); pins.size == 2 }, { opened.add(it) })
                }
            }
        }
        val pin = ui.onNodeWithContentDescription("Pin Meal plan to Home screen")
        pin.performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithText("Android couldn’t request this shortcut. Try again.").assertExists()
        pin.performClick()
        ui.onNodeWithText("Android couldn’t request this shortcut. Try again.").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(listOf(KitchenFeature.PLAN, KitchenFeature.PLAN), pins)
            assertTrue(opened.isEmpty())
            supported.value = false
        }
        pin.assertDoesNotExist()
        ui.onNodeWithText("Your Home screen doesn’t support pinning shortcuts.").assertExists()
        ui.onNodeWithText("Resume cooking").performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(listOf(KitchenFeature.COOK_NOW), opened) }
    }
}
