package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AisleReviewDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun confirmOnlyOneAisleAndReopenOffline() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val unavailable = object : DeviceModel {
            override suspend fun status() = ModelStatus.Unavailable
            override suspend fun download(progress: (Long) -> Unit) = error("Unexpected download")
            override suspend fun generate(prompt: String, tokens: Int) = error("Unexpected prompt")
        }
        val milk = Food(name = "Milk", shopping = true, note = "Keep", createdAt = 1)
        val rice = Food(name = "Rice", shopping = true, createdAt = 2)
        val checked = Food(name = "Bread", shopping = true, checked = true)
        val original = listOf(milk, rice, checked)
        val rules = Placement(app.assets)
        val showing = mutableStateOf(true)
        try {
            KitchenStore(app, key).use { db ->
                original.forEach(db::save)
                val open = ShoppingList(db.items()).open
                ui.setContent {
                    CompositionLocalProvider(LocalDeviceModel provides unavailable) {
                        MaterialTheme {
                            if (showing.value) SortAislesDialog(key.database, open, true,
                                { review, done, _ -> db.applyAisles(review, rules); done() },
                                { showing.value = false })
                        }
                    }
                }
                ui.onNodeWithText("Bread").assertDoesNotExist()
                ui.onNodeWithText("Apply (2)").assertIsEnabled()
                ui.onNodeWithText("Cancel").performClick()
                ui.runOnIdle { assertFalse(showing.value) }
                assertEquals(original.toSet(), db.items().toSet())
                ui.runOnIdle { showing.value = true }
                ui.onNodeWithText("Rice").performScrollTo().performClick()
                ui.onNodeWithText("Apply (1)").assertIsEnabled().performClick()
                ui.runOnIdle { assertFalse(showing.value) }
            }
            KitchenStore(app, key).use { db ->
                assertEquals(setOf(milk.copy(category = "Dairy"), rice, checked), db.items().toSet())
            }
        } finally { app.deleteDatabase(key.database) }
    }
}
