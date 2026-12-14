package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InvitationDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun lostGuestHandshakeKeepsLocalFoodAndShowsHowToCheckMembership() {
        val host = ui.activity
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val apple = Food(name = "Local apple")
        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#Fixture_Apple"))
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val sent = mutableListOf<String>()
            lateinit var phone: TabMessages
            val browser = TabMessages { phone.accept(it) }
            phone = TabMessages {
                browser.accept(it)
                sent.add(browser.receive(2).getString("invitation"))
                phone.fail("CHANNEL_CLOSED")
            }
            browser.send(org.json.JSONObject().put("sequence", 0).put("account", key.account)
                .put("zone", TEST_ZONE).put("environment", "development").put("invitation", true))
            fun ready() = ui.waitUntil(12_000) { ui.waitForIdle(); !kitchen.state.value.busy }
            try {
                ready()
                ui.runOnIdle { kitchen.useLocal() }
                ready()
                ui.runOnIdle { kitchen.save(apple) }
                ready()
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalInvitationConnection provides { _, offered ->
                        TabExchange(CloudSite.Development, null, phone, invitation = offered)
                    }) { if (visible) SousChef(kitchen) }
                }
                ui.runOnIdle { kitchen.invitation.value = invite }
                ui.onNodeWithText("Review in Chrome").performClick()
                ready()
                ui.onNodeWithText("I already joined", substring = true).performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Household invitation").assertDoesNotExist()
                ui.onNodeWithText(invite.code, substring = true).assertDoesNotExist()
                assertNull(kitchen.invitation.value)
                assertEquals(listOf(invite.code), sent)
                assertEquals("local", kitchen.state.value.selected)
                assertEquals(apple.id, kitchen.state.value.items.single().id)
                KitchenStore(app).use { assertEquals(apple.id, it.items().single().id) }
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
        }
    }

    @Test fun offlineInvitationWaitsForRecipeThenRequiresExplicitRetryBeforeJoining() {
        val host = ui.activity
        val args = InstrumentationRegistry.getArguments()
        // Opt in only while the development origin is unprovisioned.
        // The default run remains deterministic and entirely offline.
        val checkOrigin = args.getString("verifyMissingInviteSite") == "true"
        if (checkOrigin) check(BuildConfig.DEBUG && CloudSite.current == CloudSite.Development)
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val apple = Food(name = "Local apple")
        val plum = Food(name = "Shared plum")
        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#Fixture_Apple"))
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            var attempts = 0
            val finished = mutableListOf<Boolean>()
            fun ready() = ui.waitUntil(12_000) { ui.waitForIdle(); !kitchen.state.value.busy }
            fun await(label: String) = ui.waitUntil(if (checkOrigin && label == "Try again") 40_000 else 12_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(label: String) {
                await(label)
                ui.onNodeWithText(label).assertIsEnabled().performClick()
            }
            try {
                ready()
                ui.runOnIdle { kitchen.useLocal() }
                ready()
                assertEquals("local", kitchen.state.value.selected)
                ui.runOnIdle { kitchen.save(apple) }
                ready()
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalInvitationConnection provides { _, offered ->
                        assertEquals(invite.code, offered.code)
                        when (++attempts) {
                            1 -> if (checkOrigin) {
                                CloudTab(host, null, invitation = offered).start()
                            } else {
                                val messages = TabMessages { error("No data can be sent offline") }
                                messages.fail("SITE_UNAVAILABLE")
                                TabExchange(CloudSite.Development, null, messages, invitation = offered)
                            }
                            2 -> object : HouseholdConnection {
                                override val reviewLocal = false
                                override fun open() = object : CloudGateway {
                                    override val key = key
                                    override fun snapshot() = mapOf(plum.id to CloudRecords.food(plum).copy(tag = "owner"))
                                    override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
                                }
                                override fun finish(success: Boolean) { finished.add(success) }
                                override fun close() {}
                            }
                            else -> error("Unexpected automatic retry")
                        }
                    }) { if (visible) SousChef(kitchen) }
                }
                tap("Recipes")
                await("Your recipe book")
                ui.onNodeWithContentDescription("Add recipe").performClick()
                tap("New recipe")
                ui.onNodeWithText("Recipe title").performTextInput("Draft loaf")
                ui.runOnIdle { kitchen.invitation.value = invite }
                ui.onNodeWithText("Draft loaf").assertExists()
                ui.onNodeWithText("Household invitation").assertDoesNotExist()
                tap("Cancel")
                tap("Discard recipe")
                await("Household invitation")
                assertEquals(0, attempts)
                tap("Review in Chrome")
                await("Try again")
                ui.onNodeWithText("Chrome couldn’t verify", substring = true).assertExists()
                ui.onNodeWithText(invite.code, substring = true).assertDoesNotExist()
                assertEquals(1, attempts)
                assertEquals("local", kitchen.state.value.selected)
                assertEquals(apple.id, kitchen.state.value.items.single().id)
                if (args.getString("captureInvite") == "true") {
                    val image = ui.onNode(isDialog()).captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "invite-retry-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                tap("Try again")
                ready()
                ui.onNodeWithText("Household invitation").assertDoesNotExist()
                assertEquals(2, attempts)
                assertEquals(listOf(true), finished)
                assertEquals(key, kitchen.currentHousehold)
                assertNull(kitchen.invitation.value)
                assertNull(kitchen.transferReview.value)
                assertEquals(plum.id, kitchen.state.value.items.single().id)
                KitchenStore(app).use { assertEquals(apple.id, it.items().single().id) }
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
        }
    }
}
