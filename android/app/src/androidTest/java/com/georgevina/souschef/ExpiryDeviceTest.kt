package com.georgevina.souschef

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContextWrapper
import android.content.Intent
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.util.Consumer
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.ZonedDateTime
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpiryDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    // Send both real immutable PendingIntents back to the foreground test
    // host. No notification post, permission request or app kitchen launch.
    @Test fun expiryActionsKeepDraftsAndFilterTheRightHouseholdOffline() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val now = ZonedDateTime.now()
        val milk = Food(name = "Milk", unit = "ml", quantity = 300.toBigDecimal(), expires = now.toLocalDate())
        val rice = Food(name = "Rice", unit = "g", quantity = 500.toBigDecimal(), expires = now.toLocalDate().plusDays(10))
        val recipe = Recipe(title = "Rice pudding", ingredients = listOf(
            Ingredient("Milk", 150.0, "ml"), Ingredient("Rice", 80.0, "g")))
        val plain = Recipe(title = "Plain rice", ingredients = listOf(Ingredient("Rice", 70.0, "g")))
        val manager = requireNotNull(host.getSystemService(NotificationManager::class.java))
        val before = manager.getNotificationChannel(ExpiryAlerts.CHANNEL)?.importance
        val granted = host.alertAccess().notifications
        val models = ViewModelStore()
        val inbox = LinkedBlockingQueue<Intent>()
        val listener = Consumer<Intent> { inbox.offer(it) }
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                db.save(milk)
                db.save(rice)
                db.saveRecipe(recipe)
                db.saveRecipe(plain)
            }
            val notice = KitchenStore(app, source).use { db ->
                requireNotNull(expiryNotice(db.items(), now.toLocalDate(), 3))
            }
            val packet = Parcel.obtain()
            val restored = try {
                ExpiryAlerts.notification(host, source.database, notice, now, ComponentActivity::class.java)
                    .writeToParcel(packet, 0)
                packet.setDataPosition(0)
                Notification.CREATOR.createFromParcel(packet)
            } finally { packet.recycle() }
            assertEquals("Milk expires today.", restored.extras.getString(Notification.EXTRA_TEXT))
            assertEquals("Show in Pantry", restored.actions.single().title.toString())
            val cook = requireNotNull(restored.contentIntent)
            val pantry = requireNotNull(restored.actions.single().actionIntent)
            assertNotEquals(cook, pantry)
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun open(token: PendingIntent, expected: KitchenLink) {
                token.send()
                val delivered = requireNotNull(inbox.poll(5, TimeUnit.SECONDS)) { "Reminder action did not reach test host" }
                val request = requireNotNull(KitchenRequest.from(delivered))
                assertEquals(KitchenRequest(expected, kitchen = source.database), request)
                ui.runOnIdle { kitchen.navigate(request) }
                ui.waitForIdle()
            }
            try {
                ui.runOnIdle { host.addOnNewIntentListener(listener) }
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) {
                        if (visible) SousChef(kitchen)
                    }
                }
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
                assertEquals(source.database, kitchen.state.value.selected)
                ui.onNodeWithContentDescription("Add food").performClick()
                ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved basil")
                open(cook, KitchenLink.UseItUp)
                ui.onNodeWithText("Unsaved basil").assertExists()
                ui.runOnIdle {
                    kitchen.navigate(KitchenRequest(KitchenLink.UseSoon, kitchen = "local"))
                    assertEquals(KitchenLink.UseItUp, kitchen.navigation.value?.destination)
                }
                ui.onNodeWithText("Cancel").performClick()
                ui.onNodeWithText("Use it up").assertIsSelected()
                ui.onNodeWithText(recipe.title).assertIsDisplayed()
                ui.onNodeWithText(plain.title).assertDoesNotExist()
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.UseSoon, kitchen = "local")) }
                ui.onNodeWithText(recipe.title).assertIsDisplayed()
                open(pantry, KitchenLink.UseSoon)
                ui.onNodeWithText("Use soon · 1").assertIsSelected()
                ui.onNodeWithText(milk.name).assertIsDisplayed()
                ui.onNodeWithText(rice.name).assertDoesNotExist()
                assertEquals(before, manager.getNotificationChannel(ExpiryAlerts.CHANNEL)?.importance)
                assertEquals(granted, host.alertAccess().notifications)
            } finally {
                cook.cancel()
                pantry.cancel()
                ui.runOnIdle { host.removeOnNewIntentListener(listener); visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(setOf(milk, rice), db.items().toSet())
                assertEquals(setOf(recipe.id, plain.id), db.recipes().map { it.id }.toSet())
            }
        }
        assertFalse(host.getDatabasePath(source.database).exists())
    }
}
