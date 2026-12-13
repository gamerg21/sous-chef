package com.georgevina.souschef

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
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

    @Test fun offlineSwipeAndRemoteUnitChangeRequireExplicitReviewBeforeUpload() = reviewMilk(interrupted = false)

    @Test fun lostReplyAndNewDeductionsShowAllThreeAmountsBeforeKeepingTheHouseholdValue() =
        reviewMilk(interrupted = true)

    private fun reviewMilk(interrupted: Boolean) {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val milk = Food(name = "Whole milk", quantity = 10.toBigDecimal(), unit = "L", place = Place.Fridge)
        var server = CloudRecords.food(milk).copy(tag = newId())
        val results = mutableListOf<Boolean>()
        var writes = 0
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = mapOf(server.id to server)
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val change = operations.single()
                assertEquals(1, ++writes)
                assertEquals(server.tag, change.record.tag)
                assertEquals(if (interrupted) setOf("quantity") else setOf("quantity", "unit"), change.keys)
                assertEquals("9 L", CloudRecords.toFood(change.record).amount)
                server = change.record.copy(tag = newId())
                if (interrupted) throw IOException("Lost receipt")
                return snapshot()
            }
        }
        val host = ui.activity
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val rules = Placement(app.assets)
            KitchenStore(app, key).use { CloudSync(it, rules).sync(gateway) }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            fun await(label: String) = ui.waitUntil(12_000) {
                ui.waitForIdle()
                !kitchen.state.value.busy && ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalCloudConnection provides { _, requested ->
                        assertEquals(key, requested)
                        object : HouseholdConnection {
                            override fun open() = gateway
                            override fun finish(success: Boolean) { results.add(success) }
                            override fun close() {}
                        }
                    }) { if (visible) SousChef(kitchen) }
                }
                await("10 L")
                ui.onNodeWithTag("stock-${milk.id}").performTouchInput { swipeRight() }
                await("9 L")
                if (interrupted) {
                    ui.onNodeWithContentDescription("Household sync").performClick()
                    tap("Sync with iCloud")
                    await("iCloud may have received the last update. Sync again to verify it.")
                    ui.onNodeWithText("Close").performClick()
                    await("Verify sync")
                    ui.onNodeWithTag("stock-${milk.id}").performTouchInput { swipeRight() }
                    await("8 L")
                }
                val owner = if (interrupted) milk.copy(quantity = 7.toBigDecimal())
                    else milk.copy(quantity = 10000.toBigDecimal(), unit = "ml")
                server = CloudRecords.food(owner.copy(note = "Opened today")).copy(tag = newId())
                ui.onNodeWithContentDescription("Household sync").performClick()
                tap("Sync with iCloud")
                await("Household update")
                ui.onNodeWithText("OK").performClick()
                await("Review amount")
                val failed = if (interrupted) listOf(false, false) else listOf(false)
                assertEquals(failed, results)
                assertEquals(if (interrupted) 1 else 0, writes)
                assertTrue(kitchen.state.value.amountPending)
                ui.onNodeWithText("Review amount").assertIsDisplayed().performClick()
                await("Use household amount")
                ui.onNodeWithText("Sync with iCloud").assertIsNotEnabled()
                ui.onNodeWithText(AMOUNT_NOTICE).assertDoesNotExist()
                if (interrupted) ui.onNodeWithText("Last upload · 9 L").performScrollTo().assertIsDisplayed()
                else ui.onNodeWithText("Last upload", substring = true).assertDoesNotExist()
                ui.onNodeWithText(if (interrupted) "This device · 8 L" else "This device · 9 L").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Household · ${owner.amount}").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureAmount") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    java.io.File(host.cacheDir, if (interrupted) "lost-amount-fixture.png" else "amount-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                tap("Use household amount")
                ui.onNodeWithText("Cancel").performClick()
                assertTrue(kitchen.state.value.amountPending)
                tap(if (interrupted) "Use household amount" else "Use my amount")
                ui.onNodeWithText("Confirm amount").performClick()
                await("Amount saved on this device. Sync again to update the kitchen.")
                assertFalse(kitchen.state.value.amountPending)
                assertEquals(if (interrupted) 1 else 0, writes)
                tap("Sync with iCloud")
                await("Test kitchen synced.")
                await("No pending changes on this device")
                assertEquals(failed + true, results)
                assertEquals(1, writes)
                assertEquals("Opened today", server.string("notes"))
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                assertEquals(0, CloudSync(db, rules).sync(gateway))
                val amount = if (interrupted) 7 else 9
                assertEquals(milk.copy(quantity = amount.toBigDecimal(), note = "Opened today"), db.items().single())
                assertTrue(db.amountReviews().isEmpty())
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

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
