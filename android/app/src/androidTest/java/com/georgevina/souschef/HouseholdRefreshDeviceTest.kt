package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HouseholdRefreshDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun pullAndResumeWaitForConsentAndRetryVerifiesALostReplyOnce() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val rice = Food(name = "Brown rice", unit = "g", quantity = 500.toBigDecimal())
        val beans = Food(name = "Black beans", unit = "g", quantity = 200.toBigDecimal())
        val rows = mutableMapOf<String, CloudRecord>()
        var starts = 0
        var writes = 0
        val results = mutableListOf<Boolean>()
        val household = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++writes)
                val op = operations.single()
                assertEquals("create", op.kind)
                assertEquals(rice.id, op.record.id)
                rows[rice.id] = op.record.copy(tag = newId())
                throw IOException("Lost reply")
            }
        }
        val host = ui.activity
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            KitchenStore(app, key).use { it.save(rice) }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            fun await(label: String) = ui.waitUntil(12_000) {
                ui.waitForIdle()
                check(!kitchen.state.value.error)
                !kitchen.state.value.busy && ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            fun send() = ui.onNodeWithText("Sync with iCloud").performScrollTo().performClick()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalCloudConnection provides { _, requested ->
                        assertEquals(key, requested)
                        starts++
                        object : HouseholdConnection {
                            override fun open() = household
                            override fun finish(success: Boolean) { results.add(success) }
                            override fun close() {}
                        }
                    }) { if (visible) SousChef(kitchen) }
                }
                await("1 pending")
                ui.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
                await("1 pending change")
                ui.onNodeWithText("Last iCloud sync unknown on this phone").assertExists()
                ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                await("1 pending change")
                assertEquals(0, starts)
                send()
                await("iCloud may have received the last update. Sync again to verify it.")
                assertTrue(kitchen.state.value.awaitingReceipt)
                assertNull(kitchen.state.value.cloudSyncedAt)
                ui.onNodeWithText("Close").performClick()
                await("Verify sync")
                rows[beans.id] = CloudRecords.food(beans).copy(tag = newId())
                ui.onNodeWithContentDescription("Household sync").performClick()
                assertEquals(1, starts)
                send()
                await("Test kitchen synced.")
                await("No pending changes on this device")
                ui.onNodeWithText("Last iCloud sync · ", substring = true).assertExists()
                ui.onNodeWithText("Close").performClick()
                await("Test kitchen")
                for (tab in listOf("Recipes", "Shopping")) {
                    ui.onNode(hasText(tab) and hasClickAction()).performClick()
                    if (tab == "Recipes") {
                        await("Your recipe book")
                        ui.onNode(hasScrollAction() and hasAnyDescendant(hasText("Your recipe book")))
                            .performTouchInput { swipeDown() }
                    } else {
                        ui.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
                    }
                    await("No pending changes on this device")
                    ui.onNodeWithText("Close").performClick()
                }
                assertEquals(2, starts)
                assertEquals(listOf(false, true), results)
                assertEquals(1, writes)
                assertEquals(setOf(rice.id, beans.id), kitchen.state.value.items.map { it.id }.toSet())
                assertFalse(kitchen.state.value.awaitingReceipt)
                val stamp = requireNotNull(kitchen.state.value.cloudSyncedAt)
                KitchenStore(app, key).use { db ->
                    assertEquals(stamp, CloudSync(db, Placement(app.assets)).lastConfirmed())
                    assertEquals(500, db.items().single { it.id == rice.id }.quantity.toInt())
                }
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
        }
    }
}
