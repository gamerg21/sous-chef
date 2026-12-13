package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MembershipDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun failedChecksKeepOfflineEditsUntilConfirmedRemoval() = membership(switchAccount = false)
    @Test fun switchedAccountHidesTheHouseholdWithoutErasingEdits() = membership(switchAccount = true)

    // Simulate the verified browser port, including the second identity
    // check. No Apple service, device selection or user database is used.
    private fun membership(switchAccount: Boolean) {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val shared = Food(name = "Offline plums")
        val local = Food(name = "Local bread")
        val personal = Food(name = "Personal tea")
        val models = ViewModelStore()
        var current by mutableStateOf<Kitchen?>(null)
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val selection = KitchenSelection(app)
            KitchenStore(app).use { db ->
                check(db.writableDatabase.path == app.getDatabasePath("kitchen.db").absolutePath)
                db.save(local)
            }
            KitchenStore(app, key.personalKey()).use { db ->
                check(db.writableDatabase.path == app.getDatabasePath(key.personalKey().database).absolutePath)
                db.save(personal)
            }
            KitchenStore(app, key).use { it.save(shared) }
            selection.select(key)
            fun ready() = ui.waitUntil(12_000) {
                ui.waitForIdle()
                val state = requireNotNull(current).state.value
                check(!state.error)
                state.placement != null && !state.busy
            }
            fun stop() {
                ui.runOnIdle { current = null }
                ui.runOnIdle { models.clear() }
            }
            fun open() {
                assertEquals(key, selection.current())
                ui.runOnIdle { current = app.open(models).also { it.setup.complete() } }
                ready()
                ui.onNodeWithText(shared.name).assertIsDisplayed()
                assertEquals(1, current!!.state.value.pending)
            }
            var connection: TabExchange? = null
            fun attempt(mode: String) {
                var caller = 0
                var done: Boolean? = null
                lateinit var phone: TabMessages
                val browser = TabMessages { phone.accept(it) }
                phone = TabMessages { frame ->
                    browser.accept(frame)
                    val command = browser.receive(2)
                    if (command.optBoolean("done")) {
                        assertFalse(command.optBoolean("reopen"))
                        done = command.getBoolean("success")
                        return@TabMessages
                    }
                    val response = JSONObject().put("sequence", command.getInt("sequence"))
                    when (command.getString("path")) {
                        "public/users/caller" -> {
                            caller++
                            val account = if (caller == 2 && mode == "switch") newId() else key.account
                            response.put("response", JSONObject().put("userRecordName", account))
                        }
                        "shared/changes/zone" -> {
                            val zone = command.getJSONObject("body").getJSONArray("zones").getJSONObject(0)
                                .getJSONObject("zoneID")
                            assertEquals(key.owner, zone.getString("ownerRecordName"))
                            assertEquals(key.zone, zone.getString("zoneName"))
                            if (mode == "wrong") zone.put("ownerRecordName", newId())
                            if (mode == "legacy") response.put("error", "ZONE_NOT_FOUND")
                            else response.put("response", JSONObject().put("zoneID", zone)
                                .put("account", key.account).put("membershipEnded", true))
                        }
                        else -> error("No household write or personal read is allowed")
                    }
                    browser.send(response)
                }
                browser.send(JSONObject().put("sequence", 0).put("shared", true).put("resume", true)
                    .put("zone", key.zone).put("environment", key.environment).put("account", key.account))
                ui.onNodeWithContentDescription("Household sync").performClick()
                ui.waitUntil(8_000) { ui.onAllNodesWithText("1 pending change").fetchSemanticsNodes().isNotEmpty() }
                assertEquals(0, caller)
                ui.runOnIdle { connection = TabExchange(CloudSite.Development, key, phone) }
                ui.onNodeWithText("Sync with iCloud").performScrollTo().performClick()
                ready()
                assertNull(connection)
                assertEquals(mode == "removed", done)
                assertEquals(if (mode in listOf("switch", "removed")) 2 else 1, caller)
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalCloudConnection provides { _, requested ->
                        assertEquals(key, requested)
                        requireNotNull(connection).also { connection = null }
                    }) { current?.let { SousChef(it) } }
                }
                for (mode in listOf("legacy", "wrong")) {
                    open()
                    attempt(mode)
                    val state = current!!.state.value
                    assertEquals(1, state.pending)
                    assertEquals(key.database, state.selected)
                    assertEquals(syncMessage(CloudFailure("ACCESS_UNCONFIRMED")), state.syncStatus)
                    ui.onNodeWithText(requireNotNull(state.syncStatus)).performScrollTo().assertIsDisplayed()
                    ui.onNodeWithText("Close").performClick()
                    ui.onNodeWithText(shared.name).assertIsDisplayed()
                    stop()
                }
                open()
                attempt(if (switchAccount) "switch" else "removed")
                assertNull(selection.current())
                assertEquals("local", current!!.state.value.selected)
                ui.onNodeWithText("Household update").assertIsDisplayed()
                ui.onNodeWithText("OK").performClick()
                ui.onNodeWithContentDescription("Household sync").assertDoesNotExist()
                ui.onNodeWithText("Sync with iCloud").assertDoesNotExist()
                ui.onNodeWithText(local.name).assertIsDisplayed()
                ui.onNodeWithText(shared.name).assertDoesNotExist()
                ui.onNodeWithText(personal.name).assertDoesNotExist()
                stop()
                assertEquals(switchAccount, app.getDatabasePath(key.database).exists())
                if (switchAccount) KitchenStore(app, key).use { db ->
                    assertEquals(shared, db.items().single())
                    assertEquals(1, CloudSync(db, Placement(app.assets)).pending())
                }
                KitchenStore(app).use { assertEquals(local, it.items().single()) }
                KitchenStore(app, key.personalKey()).use { assertEquals(personal, it.items().single()) }
            } finally {
                stop()
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }
}
