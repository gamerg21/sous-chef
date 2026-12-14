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

    @Test fun closingChromeAndCancellingOnThePhoneKeepPendingEditsForManualRetry() {
        val host = ui.activity
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val models = ViewModelStore()
        val row = Food(name = "Offline peaches", shopping = true)
        val frames = java.util.concurrent.CopyOnWriteArrayList<String>()
        val sessions = mutableListOf<TabMessages>()
        FixtureApplication(host.application, key).use { app ->
            KitchenStore(app, key).use { it.save(row) }
            KitchenSelection(app).select(key)
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            val kitchen = ui.runOnIdle { app.open(models).also { it.setup.complete() } }
            var visible by mutableStateOf(true)
            fun await(label: String) = ui.waitUntil(8_000) {
                ui.waitForIdle()
                !kitchen.state.value.busy && ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            fun connect() {
                ui.onNodeWithText("Sync with iCloud").performScrollTo().performClick()
                ui.onNodeWithText("Cancel sync").performScrollTo().assertIsEnabled()
            }
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalCloudConnection provides { _, requested ->
                        assertEquals(key, requested)
                        val wire = TabMessages { frames.add(it) }
                        sessions.add(wire)
                        TabExchange(CloudSite.Development, key, wire)
                    }) { if (visible) SousChef(kitchen) }
                }
                await("1 pending")
                ui.onNodeWithContentDescription("Household sync").performClick()
                connect()
                ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                ui.waitForIdle()
                assertTrue(kitchen.state.value.syncing)
                assertEquals(1, sessions.size)
                sessions.single().accept("sc1:closed")
                await(syncMessage(CloudFailure("CHANNEL_CLOSED")))
                assertTrue(frames.isEmpty())
                connect()
                assertEquals(2, sessions.size)
                sessions.first().accept("sc1:closed")
                ui.onNodeWithText("Cancel sync").performClick()
                await("Sync cancelled.")
                assertEquals(listOf("sc1:closed"), frames)
                assertTrue(sessions.all { it.closed })
                assertEquals(1, kitchen.state.value.pending)
                assertNull(kitchen.state.value.cloudSyncedAt)
                assertEquals(key.database, kitchen.state.value.selected)
            } finally {
                ui.runOnIdle { kitchen.cancelSync(); visible = false }
                ui.runOnIdle { models.clear() }
            }
            KitchenStore(app, key).use { db ->
                assertEquals(row, db.items().single())
                assertEquals(1, CloudSync(db, Placement(app.assets)).pending())
            }
        }
    }

    @Test fun offlineSwipeAndRemoteUnitChangeRequireExplicitReviewBeforeUpload() = reviewMilk(interrupted = false)

    @Test fun lostReplyAndNewDeductionsShowAllThreeAmountsBeforeKeepingTheHouseholdValue() =
        reviewMilk(interrupted = true)

    @Test fun lostPlannedCookVerifiesBothCompletionDatesAndReviewsOnlyTheStock() =
        reviewMilk(interrupted = true, cook = true)

    private fun reviewMilk(interrupted: Boolean, cook: Boolean = false) {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val milk = Food(name = "Whole milk", quantity = 10.toBigDecimal(), unit = "L", place = Place.Fridge)
        var server = CloudRecords.food(milk).copy(tag = newId())
        val dish = Recipe(title = "Pudding", ingredients = listOf(Ingredient("Whole milk", 1.0, "L")))
        val plan = PlannedMeal(dish.id, java.time.LocalDate.now())
        val cooking = if (cook) listOf(CloudRecords.recipe(dish), CloudRecords.meal(plan))
            .associate { it.id to it.copy(tag = newId()) }.toMutableMap() else mutableMapOf()
        val results = mutableListOf<Boolean>()
        val reviews = mutableListOf<HouseholdReview>()
        var writes = 0
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = cooking + (server.id to server)
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++writes)
                assertEquals(cooking.keys + server.id, operations.map { it.record.id }.toSet())
                for (op in operations.filter { it.record.id in cooking }) {
                    assertEquals(cooking.getValue(op.record.id).tag, op.record.tag)
                    cooking[op.record.id] = op.record.copy(tag = newId())
                }
                val change = operations.single { it.record.id == server.id }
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
            KitchenStore(app, key).use { db ->
                CloudSync(db, rules).sync(gateway)
                if (cook) {
                    db.updateSession(CookSession(dish.id, 1.0, mealId = plan.id))
                    val preview = db.planner.plan(dish.ingredients, db.items(), 1.0)
                    db.applyPlan(dish, 1.0, preview, true, false, rules)
                }
            }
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
                            override fun finishReview(review: HouseholdReview) {
                                reviews.add(review)
                                finish(false)
                            }
                            override fun finish(success: Boolean) { results.add(success) }
                            override fun close() {}
                        }
                    }) { if (visible) SousChef(kitchen) }
                }
                if (!cook) {
                    await("10 L")
                    ui.onNodeWithTag("stock-${milk.id}").performTouchInput { swipeRight() }
                }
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
                if (interrupted) ui.onNodeWithText("Review now").performClick()
                else {
                    ui.onNodeWithText("Later").performClick()
                    await("Review amount")
                    ui.onNodeWithText("Review amount").assertIsDisplayed().performClick()
                }
                val failed = if (interrupted) listOf(false, false) else listOf(false)
                assertEquals(failed, results)
                assertEquals(listOf(HouseholdReview.Amount), reviews)
                assertEquals(if (interrupted) 1 else 0, writes)
                assertTrue(kitchen.state.value.amountPending)
                await("Use household amount")
                ui.onNodeWithText("Sync with iCloud").assertIsNotEnabled()
                ui.onNodeWithText(AMOUNT_NOTICE).assertDoesNotExist()
                if (interrupted) ui.onNodeWithText("Last upload · 9 L").performScrollTo().assertIsDisplayed()
                else ui.onNodeWithText("Last upload", substring = true).assertDoesNotExist()
                ui.onNodeWithText(if (interrupted) "This device · 8 L" else "This device · 9 L").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("Household · ${owner.amount}").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureAmount") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    val name = when {
                        cook -> "lost-cook-fixture.png"
                        interrupted -> "lost-amount-fixture.png"
                        else -> "amount-fixture.png"
                    }
                    java.io.File(host.cacheDir, name).outputStream().use {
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
                if (cook) {
                    val stamp = requireNotNull(db.meals().single().cookedAt)
                    assertEquals(stamp, db.recipes().single().lastCookedAt)
                    assertEquals(stamp, cooking.getValue(plan.id).fields["cookedAt"])
                    assertEquals(stamp, cooking.getValue(dish.id).fields["lastCookedAt"])
                    assertNull(db.cookSession())
                    assertEquals(1, writes)
                }
                assertTrue(db.amountReviews().isEmpty())
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    @Test fun conflictingOfflineStepSurvivesReopenCancelAndSaveBoth() = reviewBread(false)

    @Test fun lostRecipeReplyShowsSubmittedAndLaterVersionsAfterRestart() = reviewBread(true)

    @Test fun lostAmountAndRecipeReplyPausesBothReviewsUntilTheNextExplicitSync() =
        reviewBread(interrupted = true, withMilk = true)

    private fun reviewBread(interrupted: Boolean, withMilk: Boolean = false) {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val step = RecipeStep("Rest for 5 minutes.")
        val recipe = Recipe(title = "Pita bread", ingredients = listOf(Ingredient("Flour", 300.0, "g")),
            steps = listOf(step, RecipeStep("Bake.")))
        val meal = PlannedMeal(recipe.id, java.time.LocalDate.now())
        val uploadedText = "Rest for 10 minutes."
        val localText = if (interrupted) "Rest for 12 minutes." else uploadedText
        val sent = if (interrupted) 1 else 0
        val ownerText = "Rest for 15 minutes."
        val milk = Food(name = "Milk", quantity = 10.toBigDecimal(), unit = "L", place = Place.Fridge)
        val householdMilk = milk.copy(quantity = 7.toBigDecimal(), note = "Opened")
        val rows = listOfNotNull(CloudRecords.recipe(recipe), CloudRecords.meal(meal),
            if (withMilk) CloudRecords.food(milk) else null)
            .associate { it.id to it.copy(tag = newId()) }.toMutableMap()
        var writes = 0
        val results = mutableListOf<Boolean>()
        val reviews = mutableListOf<HouseholdReview>()
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                if (interrupted && writes == 0) {
                    writes++
                    assertEquals(if (withMilk) 2 else 1, operations.size)
                    if (withMilk) {
                        val amount = operations.single { it.record.id == milk.id }
                        assertEquals(setOf("quantity"), amount.keys)
                        assertEquals(rows[milk.id]?.tag, amount.record.tag)
                        assertEquals("9 L", CloudRecords.toFood(amount.record).amount)
                        rows[milk.id] = amount.record.copy(tag = newId())
                    }
                    val op = operations.single { it.record.id == recipe.id }
                    assertEquals(rows[recipe.id]?.tag, op.record.tag)
                    assertEquals(uploadedText, CloudRecords.toRecipe(op.record).steps.first().text)
                    rows[recipe.id] = op.record.copy(tag = newId())
                    throw IOException("Lost receipt")
                }
                assertEquals(sent + 1, ++writes)
                for (op in operations) {
                    assertEquals(CloudType.Recipe, op.record.type)
                    assertEquals(rows[op.record.id]?.tag, op.record.tag)
                    if (op.record.id == recipe.id) {
                        assertEquals("update", op.kind)
                        assertFalse("stepsJSON" in op.keys)
                    } else assertEquals("create", op.kind)
                    rows[op.record.id] = op.record.copy(tag = newId())
                }
                return snapshot()
            }
        }
        val host = ui.activity
        FixtureApplication(host.application, key).use { app ->
            val context = object : ContextWrapper(host) {
                override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(name, mode)
            }
            context.intelligenceSettings().edit().putBoolean("enabled", false).apply()
            val rules = Placement(app.assets)
            KitchenStore(app, key).use { assertEquals(0, CloudSync(it, rules).sync(gateway)) }
            KitchenSelection(app).select(key)
            val models = ViewModelStore()
            var current by mutableStateOf<Kitchen?>(null)
            fun state() = requireNotNull(current).state.value
            fun await(label: String) = ui.waitUntil(12_000) {
                ui.waitForIdle()
                check(!state().error)
                !state().busy && ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            fun open() {
                ui.runOnIdle { current = app.open(models).also { it.setup.complete() } }
                ui.waitUntil(12_000) { ui.waitForIdle(); !state().busy && state().placement != null }
            }
            fun stop() {
                ui.runOnIdle { current = null }
                ui.runOnIdle { models.clear() }
            }
            fun tap(label: String) = ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
            try {
                ui.setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalCloudConnection provides { _, requested ->
                        assertEquals(key, requested)
                        object : HouseholdConnection {
                            override fun open() = gateway
                            override fun finishReview(review: HouseholdReview) {
                                reviews.add(review)
                                finish(false)
                            }
                            override fun finish(success: Boolean) { results.add(success) }
                            override fun close() {}
                        }
                    }) { current?.let { SousChef(it) } }
                }
                open()
                if (withMilk) {
                    await("10 L")
                    ui.onNodeWithTag("stock-${milk.id}").performTouchInput { swipeRight() }
                    await("9 L")
                }
                ui.runOnIdle { current!!.navigate(KitchenRequest(KitchenLink.Recipe, recipe.id, key.database)) }
                val actions = ui.onNodeWithContentDescription("Recipe actions")
                fun detail() = ui.waitUntil(12_000) {
                    ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty()
                }
                detail()
                actions.performClick()
                ui.onNodeWithText("Edit").performClick()
                ui.onNodeWithText("Step 1").performScrollTo().performTextReplacement(uploadedText)
                ui.onNodeWithText("Save").performClick()
                detail()
                ui.onNodeWithContentDescription("Back to recipes").performClick()
                await(if (withMilk) "2 pending" else "1 pending")
                if (interrupted) {
                    ui.onNodeWithContentDescription("Household sync").performClick()
                    tap("Sync with iCloud")
                    await("iCloud may have received the last update. Sync again to verify it.")
                    ui.onNodeWithText("Close").performClick()
                    await("Verify sync")
                    stop()
                    KitchenStore(app, key).use { db ->
                        if (withMilk) db.save(milk.copy(quantity = 8.toBigDecimal()))
                        val currentRecipe = db.recipes().single()
                        db.saveRecipeEdit(currentRecipe, currentRecipe.copy(steps = listOf(
                            currentRecipe.steps.first().copy(text = localText), currentRecipe.steps.last())))
                    }
                    open()
                    await("Verify sync")
                }
                assertEquals(localText, state().recipes.single().steps.first().text)
                val owner = recipe.copy(notes = "Whole wheat", steps = listOf(step.copy(text = ownerText), recipe.steps.last()))
                rows[recipe.id] = CloudRecords.recipe(owner).copy(tag = newId())
                if (withMilk) rows[milk.id] = CloudRecords.food(householdMilk).copy(tag = newId())
                if (interrupted) {
                    ui.onNodeWithContentDescription("Settings").performClick()
                    tap("Household")
                } else ui.onNodeWithContentDescription("Household sync").performClick()
                tap("Sync with iCloud")
                await("Household update")
                ui.onNodeWithText("Review now").performClick()
                if (withMilk) {
                    await("Use household amount")
                    assertTrue(state().amountPending && state().recipePending)
                    ui.onNodeWithText("Sync with iCloud").assertIsNotEnabled()
                    ui.onNodeWithText("Keep both recipes").assertDoesNotExist()
                    for (line in listOf("Last upload · 9 L", "This device · 8 L", "Household · 7 L"))
                        ui.onNodeWithText(line).performScrollTo().assertIsDisplayed()
                    tap("Use household amount")
                    ui.onNodeWithText("Confirm amount").performClick()
                    await("Amount saved. Review the recipe changes next.")
                    assertFalse(state().amountPending)
                    assertTrue(state().recipePending)
                    ui.onNodeWithText("Sync with iCloud").assertIsNotEnabled()
                }
                await("Keep both recipes")
                assertEquals(sent, writes)
                assertEquals(listOf(if (withMilk) HouseholdReview.Amount else HouseholdReview.Recipe), reviews)
                stop()
                open()
                await("Review recipe changes")
                assertTrue(state().recipePending)
                ui.onNodeWithText("Review recipe changes").performClick()
                await("Keep both recipes")
                ui.onNodeWithText("Sync with iCloud").assertIsNotEnabled()
                if (interrupted) {
                    ui.onNodeWithText("Last upload").performScrollTo().assertIsDisplayed()
                    ui.onNodeWithText("1. $uploadedText", substring = true).performScrollTo().assertIsDisplayed()
                }
                ui.onNodeWithText("1. $localText", substring = true).performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("1. $ownerText", substring = true).performScrollTo().assertIsDisplayed()
                tap("Use my changes")
                ui.onNodeWithText("Cancel").performClick()
                assertTrue(state().recipePending)
                assertEquals(List(sent + 1) { false }, results)
                ui.onNodeWithText("Keep both recipes").performScrollTo().assertIsDisplayed()
                if (InstrumentationRegistry.getArguments().getString("captureRecipeReview") == "true") {
                    val image = ui.onRoot().captureToImage().asAndroidBitmap()
                    val name = if (interrupted) "lost-recipe-review-fixture.png" else "recipe-review-fixture.png"
                    java.io.File(host.cacheDir, name).outputStream().use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                tap("Keep both recipes")
                ui.onNodeWithText("Confirm choice").performClick()
                await("Recipe saved on this device. Sync again to update the kitchen.")
                assertFalse(state().recipePending)
                assertEquals(sent, writes)
                tap("Sync with iCloud")
                await("Test kitchen synced.")
                await("No pending changes on this device")
                assertEquals(List(sent + 1) { false } + true, results)
            } finally { stop() }
            KitchenStore(app, key).use { db ->
                assertEquals(0, CloudSync(db, rules).sync(gateway))
                assertEquals(sent + 1, writes)
                assertEquals(2, db.recipes().size)
                assertEquals(meal, db.meals().single())
                if (withMilk) {
                    assertEquals(householdMilk, db.items().single())
                    assertTrue(db.amountReviews().isEmpty())
                }
                assertTrue(db.recipeReviews().isEmpty())
                val original = requireNotNull(db.storedRecipe(recipe.id))
                assertEquals(ownerText, original.steps.first().text)
                assertEquals("Whole wheat", original.notes)
                val copy = db.recipes().single { it.id != recipe.id }
                assertEquals("Pita bread (copy)", copy.title)
                assertEquals(localText, copy.steps.first().text)
                assertEquals(copy, CloudRecords.toRecipe(rows.getValue(copy.id)))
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
