package com.georgevina.souschef

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContextWrapper
import android.content.Intent
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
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

    // Reading merged semantics can observe Compose state while a swipe
    // animates. Fetch after synchronization, then inspect on the UI thread.
    private fun SemanticsNodeInteraction.cardActions() = fetchSemanticsNode().let { node ->
        ui.runOnIdle { node.config[SemanticsActions.CustomActions] }
    }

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
                val row = ui.onNodeWithTag("planRecipe-${recipe.id}")
                assertEquals(listOf("Cook"), row.cardActions().map { it.label })
                row.performTouchInput { swipeRight() }
                ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session?.showing == true }
                assertEquals(recipe.id, kitchen.state.value.session?.recipeId)
                ui.onNodeWithContentDescription("Close").performClick()
                ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.session == null }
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

    @Test fun recipeSwipesTopUpOnceAndPreserveAPausedScaledCook() {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val day = java.time.LocalDate.now()
        val milk = Food(name = "Milk", unit = "ml", quantity = 300.toBigDecimal(), expires = day)
        val berries = Food(name = "Blueberries", unit = "g", quantity = 50.toBigDecimal(), expires = day.plusDays(2))
        val recipe = Recipe(title = "Berry oats", servings = 2, ingredients = listOf(
            Ingredient("Milk", 150.0, "ml"), Ingredient("Blueberries", 120.0, "g")),
            steps = listOf(RecipeStep("Combine."), RecipeStep("Chill.")))
        val open = berries.asPurchase().copy(quantity = 20.toBigDecimal(), recipeId = recipe.id, note = "Frozen")
        val manual = berries.asPurchase().copy(note = "For lunch")
        val checked = open.copy(id = newId(), checked = true)
        val other = Recipe(title = "Warm milk", ingredients = listOf(Ingredient("Milk", 100.0, "ml")))
        val timer = CookTimer("Rest", 1200)
        val paused = CookSession(recipe.id, 2.0, page = 2, showing = false, timers = listOf(timer),
            gathered = setOf(recipe.ingredients.first().id))
        val models = ViewModelStore()
        val host = ui.activity
        FixtureApplication(host.application, source).use { app ->
            KitchenStore(app, source).use { db ->
                listOf(milk, berries, open, manual, checked).forEach(db::save)
                db.saveRecipe(recipe)
                db.saveRecipe(other)
                db.updateSession(paused)
            }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun state() = kitchen.state.value
            fun ready() {
                ui.waitUntil(10_000) { ui.waitForIdle(); !state().busy && state().placement != null }
                assertFalse(state().error)
            }
            fun row(dish: Recipe) = ui.onNodeWithTag("planRecipe-${dish.id}").performScrollTo()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ready()
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.UseItUp, kitchen = source.database)) }
                val card = row(recipe)
                ui.onNodeWithText("Uses Milk (today), Blueberries (in 2 days)").assertIsDisplayed()
                if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureCookList") == "true") {
                    val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                    java.io.File(host.cacheDir, "cook-list-fixture.png").outputStream().use {
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                val buttons = card.cardActions()
                assertEquals(listOf("Resume cooking", "Add missing to shopping"), buttons.map { it.label })
                row(other).performTouchInput { swipeLeft() }
                ui.onNodeWithContentDescription("Add missing for Warm milk").assertDoesNotExist()
                card.performScrollTo().performTouchInput { swipe(center, center.copy(x = width * .12f), 380) }
                ui.onNodeWithContentDescription("Add missing for Berry oats").assertIsDisplayed()
                ui.onNodeWithContentDescription("Close actions for Berry oats").assertTextContains("Need Blueberries")
                assertEquals("20 g", state().items.single { it.id == open.id }.amount)
                if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureCookList") == "true") {
                    val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                    java.io.File(host.cacheDir, "cook-list-fixture-add.png").outputStream().use {
                        check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                ui.onNodeWithContentDescription("Add missing for Berry oats").performTouchInput { click() }
                ready()
                assertEquals("70 g", state().items.single { it.id == open.id }.amount)
                val updated = state().items.toSet()
                val topUp = updated.single { it.id == open.id }
                assertEquals(0, topUp.quantity.compareTo(70.toBigDecimal()))
                assertEquals(setOf(milk, berries, open.copy(quantity = topUp.quantity), manual, checked), updated)
                row(recipe).performTouchInput { swipeLeft() }
                ready()
                assertEquals(updated, state().items.toSet())
                val repeat = row(recipe).cardActions().last()
                ui.runOnIdle { assertTrue(repeat.action()) }
                ready()
                assertEquals(updated, state().items.toSet())
                assertEquals(paused, state().session)
                row(other).performTouchInput { swipeRight() }
                ui.onNodeWithText("You’re still cooking Berry oats.").assertIsDisplayed()
                ui.onNodeWithText("Start Warm milk instead?").assertIsDisplayed()
                ui.onNodeWithText("1 running timer will stop", substring = true).assertIsDisplayed()
                ui.onNodeWithText("Stop and switch").assertIsEnabled()
                ui.onNodeWithText("Keep cooking").performClick()
                assertEquals(paused, state().session)
                row(recipe).performTouchInput { swipe(center, center.copy(x = width * .88f), 380) }
                ui.onNodeWithContentDescription("Resume Berry oats").assertIsDisplayed().performTouchInput { click() }
                ui.waitUntil(10_000) { ui.waitForIdle(); state().session?.showing == true }
                ui.onNodeWithText("Step 2 of 2").assertExists()
                val resumed = requireNotNull(state().session)
                assertEquals(paused.copy(showing = true, touchedAt = resumed.touchedAt), resumed)
                assertEquals(updated, state().items.toSet())
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                assertEquals(5, db.items().size)
                assertEquals("70 g", db.items().single { it.id == open.id }.amount)
                assertEquals(listOf(timer), db.cookSession()?.timers)
            }
        }
    }
}
