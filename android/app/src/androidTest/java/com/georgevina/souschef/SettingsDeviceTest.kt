package com.georgevina.souschef

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun largeSettingsKeepNavigationPermissionsAndOfflineDataSeparate() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val food = Food(name = "Fixture beans")
        val models = ViewModelStore()
        val people = listOf(
            HouseholdPerson("Alexandra Thompson", true, false, false),
            HouseholdPerson("Taylor Rivera", false, false, true),
            HouseholdPerson("Invited cook", false, true, false)
        )
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { it.save(food) }
            KitchenSelection(app).select(source)
            val kitchen = ui.runOnIdle { app.open(models) }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            val prefs = PantrySettings(app)
            var visible by mutableStateOf(true)
            var scale by mutableFloatStateOf(1f)
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("captureSettings") != "true") return
                val image = ui.onRoot().captureToImage().asAndroidBitmap()
                File(host.cacheDir, "settings-fixture-$name.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            fun scroll(text: String) = ui.onNodeWithText(text).performScrollTo().assertIsDisplayed()
            fun title(text: String) {
                val layouts = mutableListOf<TextLayoutResult>()
                ui.onNode(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                if (layout.hasVisualOverflow) capture("overflow")
                assertFalse("$text · ${layout.lineCount} lines · ${layout.size} · ${layout.layoutInput.style.fontSize}",
                    layout.hasVisualOverflow)
            }
            fun back() = ui.onNodeWithContentDescription("Back").performClick()
            try {
                ui.waitUntil(10_000) { !kitchen.state.value.busy && kitchen.state.value.selected == source.database }
                ui.setContent {
                    val state by kitchen.state.collectAsState()
                    CompositionLocalProvider(LocalContext provides context,
                        LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        MaterialTheme(colorScheme = kitchenColors()) {
                            if (visible) KitchenSettings(kitchen, state.copy(people = people), prefs, "") { visible = false }
                        }
                    }
                }
                title("Settings")
                capture("home")
                ui.runOnIdle { scale = 2f }
                scroll("Sync and Storage").performClick()
                capture("storage")
                title("Sync and Storage")
                scroll("Household").performClick()
                title("Household")
                scroll("Invited cook")
                capture("people")
                back()
                title("Sync and Storage")
                ui.onNodeWithText("Household").assertIsDisplayed()
                back()
                scroll("Notifications").performClick()
                title("Notifications")
                scroll("Daily expiry reminder").assertIsOff()
                scroll("7 days").performClick()
                ui.onNodeWithText("7 days").assertIsSelected()
                capture("days")
                scroll("Lock screen countdown").assertIsOff().performClick()
                scroll("Repeat timer sound").assertIsOff()
                scroll("Lock screen countdown").assertIsOn()
                capture("clock")
                back()
                scroll("Intelligence and Lookups").performClick()
                title("Intelligence and Lookups")
                capture("intelligence")
                scroll("Companion server").performClick()
                title("Companion server")
                back()
                title("Intelligence and Lookups")
                back()
                scroll("Community").performClick()
                scroll("Blocked cooks and hidden recipes").performClick()
                title("Blocked and hidden")
                back()
                ui.onNodeWithText("Blocked cooks and hidden recipes").assertIsDisplayed()
                back()
                scroll("Shortcuts").performClick()
                scroll("Resume cooking")
                capture("shortcuts")
                back()
                scroll("Notifications").performClick()
                scroll("7 days").assertIsSelected()
                scroll("Lock screen countdown").assertIsOn()
                back()
                back()
                ui.runOnIdle { assertFalse(visible) }
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            assertTrue(TimerAlerts.lockScreenClock(app))
            assertEquals(7, PantrySettings(app).days)
            assertFalse(PantrySettings(app).remind)
            assertEquals(source, KitchenSelection(app).current())
            KitchenStore(app, source).use { assertEquals(listOf(food), it.items()) }
        }
    }
}
