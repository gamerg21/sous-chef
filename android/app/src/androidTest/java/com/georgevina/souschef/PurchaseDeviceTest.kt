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
import java.io.IOException
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PurchaseDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun quickRequestMergesBeforeCheckoutAndRecoversWithoutDoubleStocking() {
        val host = ui.activity
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val owner = Food(name = "Black beans", quantity = 1.toBigDecimal(), unit = "cans", shopping = true,
            category = "Other", note = "For soup", createdAt = 1750000000000L)
        var remote = CloudRecords.food(owner).copy(tag = newId())
        var commits = 0
        val gateway = object : CloudGateway {
            override val key = source
            override fun snapshot() = mapOf(remote.id to remote)
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val original = operations.single { it.record.id == owner.id }
                assertEquals(remote.tag, original.record.tag)
                when (++commits) {
                    1 -> {
                        assertEquals("update", original.kind)
                        assertEquals(setOf("quantity"), original.keys)
                        assertEquals(2.0, original.record.number("quantity")?.toDouble())
                    }
                    2 -> {
                        assertEquals("update", original.kind)
                        assertEquals(setOf("checked"), original.keys)
                        assertEquals(1L, original.record.number("checked")?.toLong())
                    }
                    3 -> {
                        assertEquals("delete", original.kind)
                        assertEquals(2, operations.size)
                        assertEquals(CloudType.PantryItem, operations.single { it.kind == "create" }.record.type)
                    }
                    else -> fail("Unexpected repeat checkout")
                }
                remote = operations.single { it.kind != "delete" }.record.copy(tag = newId())
                if (commits == 3) throw IOException("Lost checkout receipt")
                return snapshot()
            }
        }
        FixtureApplication(host.application, source).use { app ->
            val placement = Placement(app.assets)
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            var visible by mutableStateOf(true)
            fun ready() = ui.waitUntil(10_000) {
                ui.waitForIdle()
                val current = kitchen.state.value
                !current.busy && !current.error && current.selected == source.database && current.placement != null
            }
            fun exchange() {
                KitchenStore(app, source).use { db ->
                    val sync = CloudSync(db, placement)
                    assertEquals(1, sync.sync(gateway))
                    assertEquals(0, sync.pending())
                }
                ui.runOnIdle { kitchen.reload() }
                ready()
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ready()
                ui.onNodeWithText("Shopping").performClick()
                val entry = ui.onNodeWithTag("shoppingQuickEntry")
                entry.performTextReplacement("2 (14 oz) cans of **black beans**")
                entry.performImeAction()
                ready()
                entry.performImeAction()
                assertNotEquals(owner.id, kitchen.state.value.items.single().id)
                exchange()
                assertEquals(owner.id, kitchen.state.value.items.single().id)
                ui.onNodeWithContentDescription("Bought Black beans").assertIsOff().performClick()
                ready()
                exchange()
                ui.onNodeWithText("Put away (1)").performClick()
                ui.onNodeWithContentDescription("Amount of Black beans").assertTextContains("2")
                ui.onNodeWithText("Add to pantry").performClick()
                ready()
                assertEquals(2, kitchen.state.value.pending)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                val sync = CloudSync(db, placement)
                assertEquals("Lost checkout receipt", assertThrows(IOException::class.java) { sync.sync(gateway) }.message)
                assertTrue(sync.awaitingReceipt())
            }
            KitchenStore(app, source).use { db ->
                val sync = CloudSync(db, placement)
                assertEquals(0, sync.sync(gateway))
                assertFalse(sync.awaitingReceipt())
                assertEquals(0, sync.pending())
                assertEquals(3, commits)
                val stock = db.items().single()
                assertFalse(stock.shopping)
                assertEquals(remote.id, stock.id)
                assertEquals("2 cans", stock.amount)
                assertEquals(owner.note, stock.note)
                assertEquals(owner.name, stock.name)
            }
        }
    }

    @Test fun reviewSurvivesReopenAndOnlyDiscardsTheSecondPurchaseAfterConfirmation() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val line = Food(name = "Tea", shopping = true, checked = true, unit = "box", quantity = 2.toBigDecimal())
        val fromOtherDevice = Food(name = "Tea", quantity = 3.toBigDecimal(), unit = "box")
        val rows = mutableMapOf(line.id to CloudRecords.food(line).copy(tag = newId()))
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                error("Must not upload a duplicate")
        }
        FixtureApplication(host.application, key).use { app ->
            val rules = Placement(app.assets)
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                sync.sync(gateway)
                db.putAway()
                rows.clear()
                rows[fromOtherDevice.id] = CloudRecords.food(fromOtherDevice).copy(tag = newId())
                assertThrows(CheckoutConflict::class.java) { sync.sync(gateway) }
                assertEquals(2, sync.pending())
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun await(text: String) = ui.waitUntil(10_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy && kitchen.state.value.placement != null }
                ui.onNodeWithText("Review purchase").assertIsDisplayed().performClick()
                await("Sync and Storage")
                await("Review purchase")
                ui.onNodeWithText("Tea · 2 box · Pantry").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureCart") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "conflict-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                tap("Keep as another purchase")
                ui.onNodeWithText("Cancel").performClick()
                assertEquals(2, kitchen.state.value.pending)
                tap("Use household stock")
                ui.onNodeWithText("Discard local batch").performClick()
                await("No pending changes on this device")
                assertTrue(kitchen.state.value.items.isEmpty())
                assertEquals(0, kitchen.state.value.pending)
                ui.onNodeWithText("Review purchase").assertDoesNotExist()
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                assertEquals(0, CloudSync(db, rules).sync(gateway))
                assertEquals(fromOtherDevice.id, db.items().single().id)
                assertEquals("3 box", db.items().single().amount)
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    @Test fun updatedRequestsSurviveReopenAndOnlyTheApprovedOneIsRemoved() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val tea = Food(name = "Tea", shopping = true, checked = true, unit = "box")
        val jam = Food(name = "Jam", shopping = true, checked = true, unit = "jar")
        val changedTea = tea.copy(name = "Black tea", quantity = 3.toBigDecimal(), note = "Decaf", checked = false)
        val changedJam = jam.copy(note = "Apricot")
        val rows = mutableMapOf<String, CloudRecord>()
        fun put(line: Food) { rows[line.id] = CloudRecords.food(line).copy(tag = newId()) }
        put(tea)
        put(jam)
        var calls = 0
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++calls)
                assertEquals(listOf(jam.id), operations.filter { it.kind == "delete" }.map { it.record.id })
                assertEquals(2, operations.count { it.kind == "create" })
                for (op in operations) {
                    assertEquals(rows[op.record.id]?.tag, op.record.tag)
                    if (op.kind == "delete") rows.remove(op.record.id)
                    else rows[op.record.id] = op.record.copy(tag = newId())
                }
                return rows.toMap()
            }
        }
        FixtureApplication(host.application, key).use { app ->
            val rules = Placement(app.assets)
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                sync.sync(gateway)
                db.putAway()
                put(changedTea)
                put(changedJam)
                val problem = assertThrows(CheckoutConflict::class.java) { sync.sync(gateway) }
                assertEquals("CHECKOUT_EDITED", problem.code)
                assertEquals(2, db.checkoutReviews().size)
            }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun await(text: String) = ui.waitUntil(10_000) {
                ui.waitForIdle()
                ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                await("Review purchase")
                ui.onNodeWithText("Review purchase").assertIsDisplayed().performClick()
                await("Review purchases (2)")
                ui.onNodeWithText("Apricot").performScrollTo().assertIsDisplayed()
                tap("Remove as purchased")
                ui.onNodeWithText("Cancel").performClick()
                assertEquals(4, kitchen.state.value.pending)
                tap("Remove as purchased")
                ui.onNodeWithText("Confirm removal").performClick()
                await("Black tea · 3 box")
                ui.onNodeWithText("Tea · 1 box · Pantry").assertExists()
                ui.onNodeWithText("Decaf").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Still needed").assertExists()
                ui.onNodeWithText("Remove as purchased").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureCart") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    File(host.cacheDir, "updated-request-fixture.png").outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                tap("Keep on shopping list")
                ui.onNodeWithText("Keep grocery").performClick()
                await("Grocery kept. Sync again to update the pantry.")
                assertFalse(kitchen.state.value.checkoutPending)
                assertEquals(3, kitchen.state.value.pending)
                assertEquals("Decaf", kitchen.state.value.items.single { it.shopping }.note)
                assertEquals(0, calls)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(3, sync.sync(gateway))
                assertEquals(0, sync.sync(gateway))
                assertEquals(1, calls)
                assertEquals(3, rows.size)
                assertEquals("Decaf", rows.getValue(tea.id).string("note"))
                assertEquals(setOf("Tea", "Jam"), db.items().filterNot { it.shopping }.map { it.name }.toSet())
                assertEquals(0, sync.pending())
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    @Test fun ownerEditDuringCheckoutThenLostReceiptKeepsOneRefillAndOneNewBatch() {
        val source = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val host = ui.activity
        val day = LocalDate.now()
        val empty = Food(name = "Farm Milk", brand = "Farm", note = "Whole", quantity = 0.toBigDecimal(),
            unit = "ml", place = Place.Fridge, createdAt = 100)
        val older = empty.copy(id = newId(), createdAt = 50)
        val existing = empty.copy(id = newId(), quantity = 300.toBigDecimal(), expires = day.plusDays(1))
        val milk = Food(name = "Milk", unit = "ml", quantity = 500.toBigDecimal(), shopping = true, checked = true)
        val jam = Food(name = "Jam", unit = "", unspecified = true, shopping = true, checked = true,
            note = "Orange; plus 2 for planned meals")
        val open = Food(name = "Cocoa", shopping = true)
        val rows = listOf(empty, older, existing, milk, jam, open).associate {
            it.id to CloudRecords.food(it).copy(tag = newId())
        }.toMutableMap()
        var writes = 0
        val gateway = object : CloudGateway {
            override val key = source
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++writes)
                assertEquals(4, operations.size)
                assertEquals(setOf(milk.id, jam.id), operations.filter { it.kind == "delete" }.map { it.record.id }.toSet())
                assertEquals(empty.id, operations.single { it.kind == "update" }.record.id)
                assertEquals("Jam", operations.single { it.kind == "create" }.record.string("name"))
                for (op in operations) {
                    val id = op.record.id
                    assertEquals(rows[id]?.tag, op.record.tag)
                    if (op.kind == "delete") rows.remove(id) else rows[id] = op.record.copy(tag = newId())
                }
                throw IOException("Lost receipt after commit")
            }
        }
        val models = ViewModelStore()
        FixtureApplication(host.application, source).use { app ->
            val placement = Placement(app.assets)
            fun sync(db: KitchenStore) = CloudSync(db, placement).sync(gateway)
            KitchenStore(app, source).use { assertEquals(0, sync(it)) }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            fun ready() {
                ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy && kitchen.state.value.placement != null }
                assertFalse(kitchen.state.value.error)
                assertEquals(source.database, kitchen.state.value.selected)
            }
            fun tap(text: String) = ui.onNodeWithText(text).assertIsEnabled().performClick()
            fun amount(name: String) = ui.onNodeWithContentDescription("Amount of $name")
            fun capture() {
                if (InstrumentationRegistry.getArguments().getString("captureCart") != "true") return
                val image = ui.onRoot().captureToImage().asAndroidBitmap()
                File(host.cacheDir, "purchase-fixture.png").outputStream().use {
                    check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            fun verify(items: List<Food>) {
                assertEquals(5, items.size)
                assertEquals(open.id, items.single { it.shopping }.id)
                assertTrue(items.none { it.id == milk.id || it.id == jam.id })
                assertTrue(items.single { it.id == older.id }.out)
                assertEquals("300 ml", items.single { it.id == existing.id }.amount)
                val refill = items.single { it.id == empty.id }
                assertEquals("750 ml", refill.amount)
                assertEquals("Whole", refill.note)
                assertEquals("Farm", refill.brand)
                assertEquals(Place.Fridge, refill.place)
                val fresh = items.single { it.name == "Jam" }
                assertEquals("250 g", fresh.amount)
                assertEquals("Orange", fresh.note)
                assertEquals(Place.Freezer, fresh.place)
                assertEquals(day.plusDays(14), fresh.expires)
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context) { if (visible) SousChef(kitchen) }
                }
                ready()
                ui.runOnIdle { kitchen.navigate(KitchenRequest(KitchenLink.Shopping, kitchen = source.database)) }
                tap("Put away (2)")
                amount("Jam").performTextReplacement("0")
                ui.onNodeWithText("Add to pantry").assertIsNotEnabled()
                amount("Jam").performTextReplacement("250")
                ui.onNodeWithContentDescription("Choose unit for Jam").performClick()
                ui.onNodeWithText("g").performScrollTo().performClick()
                ui.onAllNodesWithText("Freezer")[0].performClick()
                ui.onAllNodesWithText("Add expiry date")[0].performClick()
                ui.onNodeWithText("2 weeks").performScrollTo().performClick()
                // A second connection receives an edit while the original
                // view model still displays the initial cart.
                rows[milk.id] = CloudRecords.food(milk.copy(quantity = 750.toBigDecimal(), note = "Owner edit"))
                    .copy(tag = newId())
                KitchenStore(app, source).use { assertEquals(0, sync(it)) }
                tap("Add to pantry")
                ready()
                ui.onNodeWithText("Cart changed").assertIsDisplayed()
                ui.onNodeWithText("Add to pantry").assertIsNotEnabled()
                assertEquals(0, kitchen.state.value.pending)
                assertEquals(0, writes)
                tap("Review changes")
                amount("Jam").assertTextContains("250")
                ui.onNodeWithText(day.plusDays(14).expiryLabel()).assertIsDisplayed()
                amount("Milk").performScrollTo().assertTextContains("750")
                ui.onNodeWithText("Owner edit").assertIsDisplayed()
                capture()
                tap("Add to pantry")
                ready()
                verify(kitchen.state.value.items)
                assertEquals(4, kitchen.state.value.pending)
                assertEquals(0, writes)
            } finally {
                ui.runOnIdle { visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, source).use { db ->
                verify(db.items())
                assertEquals("Lost receipt after commit", assertThrows(IOException::class.java) { sync(db) }.message)
                assertTrue(CloudSync(db, placement).awaitingReceipt())
            }
            KitchenStore(app, source).use { db ->
                assertEquals(0, sync(db))
                assertEquals(1, writes)
                assertEquals(0, CloudSync(db, placement).pending())
                assertFalse(CloudSync(db, placement).awaitingReceipt())
                verify(db.items())
                verify(rows.values.map { CloudRecords.toFood(it, placement = placement) })
            }
        }
        assertFalse(host.getDatabasePath(source.database).exists())
    }
}
