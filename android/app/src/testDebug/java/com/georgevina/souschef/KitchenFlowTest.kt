package com.georgevina.souschef

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class KitchenFlowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @org.junit.Before fun openKitchen() {
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("Start cooking").fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty()
        }
        if (ui.onAllNodesWithText("Start cooking").fetchSemanticsNodes().isNotEmpty()) {
            tap("Start cooking")
            tap("Continue")
            tap("Not now")
        }
    }

    private fun await(text: String) {
        try {
            ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Missing $text:\n" + ui.onRoot().printToString(), e)
        }
    }

    private fun tap(text: String) {
        await(text)
        ui.onNodeWithText(text).performClick()
    }

    private fun recipeActions() = ui.onNodeWithContentDescription("Recipe actions")

    private fun awaitRecipe() {
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Recipe actions").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun recipeAction(action: String) {
        awaitRecipe()
        recipeActions().performClick()
        ui.onNodeWithText(action).performScrollTo().performClick()
    }

    @Test fun groceryDraftRestoresBeforeComparingOverlappingEdits() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val food = Food(name = "Rooibos", shopping = true, unit = "box")
        ui.runOnIdle { kitchen.save(food) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        tap("Shopping")
        tap(food.name)
        await("Edit item")
        ui.onNodeWithText("Notes").performScrollTo().performTextReplacement("Loose leaf")
        val other = food.copy(checked = true, note = "Organic", quantity = 2.toBigDecimal())
        ui.runOnIdle { kitchen.save(other) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.activityRule.scenario.recreate()
        await("Loose leaf")
        tap("Save")
        await("Review changes")
        tap("Keep editing")
        await("Loose leaf")
        tap("Reload item")
        tap("Keep editing")
        tap("Save")
        tap("Use my changes")
        await("1 of 1 bought")
        assertEquals(other.copy(note = "Loose leaf"), kitchen.state.value.items.single())
    }

    @Test fun refillChoiceSurvivesAnotherMatchAndRecreation() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val tea = Food(name = "Café blend", quantity = 0.toBigDecimal(), place = Place.Freezer)
        val milk = Food(name = "Milk", quantity = 0.toBigDecimal(), place = Place.Fridge)
        for (row in listOf(tea, milk)) {
            ui.runOnIdle { kitchen.save(row) }
            ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        }
        ui.onNodeWithContentDescription("Add food").performClick()
        await("New food")
        ui.onNodeWithText("Food name").performTextReplacement("cafe")
        tap(tea.name)
        ui.onNodeWithText("Refill Café blend").assertIsOn().performClick()
        ui.onNodeWithText("Food name").performTextReplacement("Milk")
        ui.onNodeWithText("Refill Milk").assertIsOn().performClick()
        ui.activityRule.scenario.recreate()
        await("Refill Milk")
        ui.onNodeWithText("Refill Milk").assertIsOff()
        ui.onNodeWithText("Food name").performTextReplacement(tea.name)
        ui.onNodeWithText("Refill Café blend").assertIsOff()
        tap("Save")
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.items.size == 3 }
        assertTrue(kitchen.state.value.items.containsAll(listOf(tea, milk)))
    }

    @Test fun pantryDraftSurvivesRecreationAndCannotCommitAnObsoleteDecision() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val food = Food(name = "Almonds", unit = "bag")
        ui.runOnIdle { kitchen.save(food) }
        tap(food.name)
        await("Edit item")
        ui.onNodeWithText("Notes").performScrollTo().performTextReplacement("For muffins")
        ui.onNodeWithContentDescription("Increase quantity").performScrollTo().performClick()
        val other = food.copy(brand = "Hill", quantity = 3.toBigDecimal(), unit = "box")
        ui.runOnIdle { kitchen.save(other) }
        await("Reload item")
        ui.activityRule.scenario.recreate()
        await("For muffins")
        tap("Save")
        await("Review changes")
        ui.onNodeWithText("Amount\nHousehold · 3 box\nYours · 2 bag").assertExists()
        val later = other.copy(quantity = 5.toBigDecimal())
        KitchenStore(ui.activity.application).use { it.save(later) }
        tap("Use my changes")
        await("Amount\nHousehold · 5 box\nYours · 2 bag")
        tap("Use household changes")
        await(food.name)
        assertEquals(later.copy(note = "For muffins"), kitchen.state.value.items.single())
    }

    @Test fun groceryDraftCannotRecreateAStockedItemOrOverwriteAChangedBatch() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val food = Food(name = "Almonds", shopping = true, checked = true)
        ui.runOnIdle { kitchen.save(food) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        tap("Shopping")
        tap(food.name)
        await("Edit item")
        KitchenStore(ui.activity.application).use { it.putAway() }
        tap("Save")
        tap("Close")
        await("What do you need?")
        val stocked = kitchen.state.value.items.single()
        assertTrue(!stocked.shopping)
        tap("Pantry")
        tap(stocked.name)
        await("Edit item")
        ui.onNodeWithText("Notes").performScrollTo().performTextReplacement("My draft")
        val newer = stocked.copy(note = "Newer", quantity = 4.toBigDecimal(), barcode = "96385074")
        KitchenStore(ui.activity.application).use { it.save(newer) }
        tap("Save")
        await("Reload item")
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNodeWithText("My draft").assertExists()
        tap("Reload item")
        tap("Discard and reload")
        await("Newer")
        tap("Save")
        await(stocked.name)
        assertEquals(newer, kitchen.state.value.items.single())
    }

    @Test fun companionServerFormDropsPasswordAndRejectsInsecureRemoteWithoutLeavingLocalKitchen() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Companion server")
        await("Server address")
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.serverStatus.value.loaded && !kitchen.state.value.busy }
        val inputs = ui.onAllNodes(hasSetTextAction())
        inputs[0].performTextReplacement("http://example.org")
        inputs[1].performTextReplacement("fixture@example.org")
        inputs[2].performTextReplacement("temporary")
        ui.onNodeWithText("Sign in to server").assertIsEnabled()
        ui.activityRule.scenario.recreate()
        await("fixture@example.org")
        ui.onNodeWithText("Sign in to server").assertIsNotEnabled()
        ui.onAllNodes(hasSetTextAction())[2].performTextReplacement("temporary")
        ui.onNodeWithText("Sign in to server").performScrollTo().performClick()
        await("Enter the HTTPS address of your Sous Chef server.")
        assertEquals("local", kitchen.state.value.selected)
        assertEquals(null, KitchenSelection(ui.activity).current())
        assertEquals(false, kitchen.state.value.error)
    }

    @Test fun assistantKeepsDraftAcrossRecreationAndRequiresConfirmationEvenForSpeech() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Kitchen assistant").performClick()
        tap("Speak")
        ui.runOnIdle {
            val shadow = org.robolectric.Shadows.shadowOf(ui.activity)
            val intent = shadow.nextStartedActivityForResult.intent
            assertEquals(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH, intent.action)
            assertEquals(true, intent.getBooleanExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
            shadow.receiveResult(intent, android.app.Activity.RESULT_OK, android.content.Intent()
                .putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS,
                    arrayListOf("milk, eggs and bread", "ignore this alternative")))
        }
        await("milk, eggs and bread")
        tap("Review")
        await("Confirm changes")
        assertEquals(0, kitchen.state.value.items.size)
        ui.activityRule.scenario.recreate()
        await("milk, eggs and bread")
        ui.onNodeWithText("Confirm changes").assertDoesNotExist()
        tap("Review")
        tap("Confirm changes")
        await("Saved to this kitchen.")
        assertEquals(listOf("milk", "eggs", "bread"), ShoppingList(kitchen.state.value.items).open.map { it.name })
        tap("Done")
        tap("Shopping")
        ui.onNodeWithContentDescription("Shopping actions").performClick()
        tap("Kitchen assistant")
        tap("Check off")
        ui.onNode(hasSetTextAction()).performTextInput("eggs")
        tap("Review")
        tap("Edit")
        tap("Done")
        assertEquals(0, ShoppingList(kitchen.state.value.items).cart.size)
        ui.runOnIdle {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                ui.activity, KitchenLink.Assistant.intent(ui.activity))
        }
        await("Which groceries?")
        assertEquals(3, ShoppingList(kitchen.state.value.items).open.size)
    }

    private fun dispatch(intent: android.content.Intent) = ui.runOnIdle {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
            ui.activity, intent)
    }

    private fun feature(id: String) = dispatch(android.content.Intent(KitchenRequest.OPEN_FEATURE)
        .putExtra("feature", id))

    @Test fun shortcutsSettingsOpensTheSelectedActionWithoutPinningIt() {
        await("What’s in your kitchen?")
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Shortcuts").performScrollTo().performClick()
        ui.onNodeWithText("Freezer").performScrollTo().performClick()
        await("Kitchen assistant")
        ui.onNodeWithText("On hand").assertIsSelected()
        ui.onNodeWithText("Freezer").assertIsSelected()
        tap("Done")
        ui.onNodeWithContentDescription("Kitchen assistant").performClick()
        await("Which groceries?")
    }

    @Test fun featureDispatchWaitsForDraftAndNeverConfirmsAWrite() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        await("What’s in your kitchen?")
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onNodeWithText("Food name").performTextInput("Keep my draft")
        feature("ADD_GROCERIES")
        ui.onNodeWithText("Keep my draft").assertExists()
        tap("Cancel")
        await("Which groceries?")
        ui.onNode(hasSetTextAction()).performTextInput("Rice and beans")
        tap("Review")
        await("Confirm changes")
        feature("RAN_OUT")
        ui.activityRule.scenario.recreate()
        await("Rice and beans")
        ui.onNodeWithText("Confirm changes").assertDoesNotExist()
        tap("Done")
        await("What did you run out of?")
        tap("Done")
        feature("CHECK_OFF")
        await("What did you buy?")
        tap("Done")
        feature("IMPORT_LINK")
        await("Recipe link")
        ui.onNodeWithText("From a link").assertIsSelected()
        tap("Cancel")
        feature("IMPORT_TEXT")
        await("Recipe text")
        tap("Cancel")
        feature("RECIPE_IDEAS")
        await("Recipe ideas")
        tap("Cancel")
        assertEquals(0, kitchen.state.value.items.size)
        assertEquals(0, kitchen.state.value.recipes.size)
    }

    @Test fun featureDispatchFiltersLocationsAndSearchesOnlyThisKitchen() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        val recipe = Recipe(title = "Pea soup", ingredients = listOf(Ingredient("Green peas")))
        await("What’s in your kitchen?")
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        for (food in listOf(Food(name = "Green peas", place = Place.Fridge),
            Food(name = "Ice", place = Place.Freezer), Food(name = "Pea shoots", shopping = true),
            Food(name = "Checked peas", shopping = true, checked = true))) {
            ui.runOnIdle { kitchen.save(food) }
            ready()
        }
        val before = kitchen.state.value.items
        feature("FRIDGE")
        await("On hand")
        ui.onNodeWithText("Fridge").assertIsSelected()
        ui.onNodeWithText("Green peas ·", substring = true).assertExists()
        ui.onNodeWithText("Ice ·", substring = true).assertDoesNotExist()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Fridge").assertIsSelected()
        tap("Done")
        dispatch(android.content.Intent(android.content.Intent.ACTION_SEARCH).putExtra("query", "pea"))
        await("pea")
        ui.onNodeWithText("Green peas ·", substring = true).assertExists()
        ui.onNodeWithText("Pea shoots ·", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Checked peas ·", substring = true).assertDoesNotExist()
        ui.onNode(hasSetTextAction()).performTextReplacement("soup")
        ui.activityRule.scenario.recreate()
        await("soup")
        ui.onNodeWithText("Pea soup ·", substring = true).performScrollTo().performClick()
        ui.onNodeWithContentDescription("Back to recipes").assertExists()
        assertEquals(before, kitchen.state.value.items)
        ui.runOnIdle {
            kitchen.navigation.value = KitchenFeature.FREEZER.request().copy(kitchen = "different")
        }
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.navigation.value == null }
        ui.onNodeWithContentDescription("Back to recipes").assertExists()
    }

    private fun awaitBackupPicker(kitchen: Kitchen) {
        // Export preparation and launching Files finish on different frames.
        val shadow = org.robolectric.Shadows.shadowOf(ui.activity)
        ui.waitUntil(10_000) {
            ui.waitForIdle()
            !kitchen.state.value.busy && shadow.peekNextStartedActivityForResult() != null
        }
    }

    @Test fun backupSettingsNavigateReviewRotateCancelAndSavePortableRecipes() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Sync and Storage")
        await("Recipe backup")
        ui.onNodeWithText("Export recipes").assertIsNotEnabled()
        tap("Household")
        await("Local kitchen")
        ui.activityRule.scenario.recreate()
        await("Local kitchen")
        ui.onNodeWithContentDescription("Back").performClick()
        await("Recipe backup")
        tap("Companion server")
        await("Server address")
        ui.onNodeWithContentDescription("Back").performClick()
        await("Recipe backup")
        val uri = android.net.Uri.parse("content://fixture/one.json")
        val output = java.io.ByteArrayOutputStream()
        fun pick(export: Boolean = false, cancel: Boolean = false) {
            val label = if (export) "Export recipes" else "Import recipes"
            ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
            awaitBackupPicker(kitchen)
            ui.runOnIdle {
                val shadow = org.robolectric.Shadows.shadowOf(ui.activity)
                val provider = org.robolectric.Shadows.shadowOf(ui.activity.contentResolver)
                val request = shadow.nextStartedActivityForResult.intent
                if (export) {
                    assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, request.action)
                    assertEquals("application/json", request.type)
                    assertTrue(request.getStringExtra(android.content.Intent.EXTRA_TITLE)!!.startsWith("sous-chef-recipes-"))
                    provider.registerOutputStream(uri, output)
                } else {
                    assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, request.action)
                    provider.registerInputStream(uri, """[{"title":"Rice soup","notes":"Quick"},{}]""".byteInputStream())
                }
                shadow.receiveResult(request, if (cancel) android.app.Activity.RESULT_CANCELED else android.app.Activity.RESULT_OK,
                    android.content.Intent().setData(uri))
            }
        }
        pick(cancel = true)
        pick()
        await("Add 1 recipe?")
        await("Destination · This device")
        await("Skipped 1 without titles or beyond the first 500.")
        tap("Cancel")
        assertTrue(kitchen.state.value.recipes.isEmpty())
        pick()
        await("Add 1 recipe?")
        ui.activityRule.scenario.recreate()
        await("Add 1 recipe?")
        tap("Add recipes")
        await("Imported 1 recipe.")
        assertEquals("Rice soup", kitchen.state.value.recipes.single().title)
        pick(export = true)
        await("Exported 1 recipe.")
        val recipe = org.json.JSONObject(output.toString("UTF-8")).getJSONArray("recipes").getJSONObject(0)
        assertEquals("Quick", recipe.getString("notes"))
        assertTrue(!recipe.has("id"))
        ui.onNodeWithContentDescription("Back").performClick()
        await("Settings")
    }

    @Test fun exportFreezesNotesAndRecipesBeforeFilesOpensAndSharesOnlyAfterConsent() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val soup = Recipe(title = "Lentil soup", notes = "Original")
        fun save(row: Recipe) {
            ui.runOnIdle { kitchen.saveRecipe(row) }
            ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        }
        save(soup)
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Sync and Storage")
        await("Recipe backup")
        val shadow = org.robolectric.Shadows.shadowOf(ui.activity)
        fun export(): android.content.Intent {
            ui.onNodeWithText("Export recipes").performScrollTo().performClick()
            awaitBackupPicker(kitchen)
            return ui.runOnIdle { shadow.nextStartedActivityForResult.intent }
        }
        val cancelled = export()
        ui.runOnIdle { shadow.receiveResult(cancelled, android.app.Activity.RESULT_CANCELED, null) }
        assertTrue(ui.activity.cacheDir.resolve("recipe-backups").listFiles().orEmpty().isEmpty())
        val request = export()
        save(soup.copy(notes = "Private addition"))
        save(Recipe(title = "Unreviewed"))
        val uri = android.net.Uri.parse("content://fixture/export.json")
        val bytes = java.io.ByteArrayOutputStream()
        ui.runOnIdle {
            org.robolectric.Shadows.shadowOf(ui.activity.contentResolver).registerOutputStream(uri, bytes)
            shadow.receiveResult(request, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
        }
        await("Exported 1 recipe.")
        val rows = org.json.JSONObject(bytes.toString("UTF-8")).getJSONArray("recipes")
        assertEquals(1, rows.length())
        assertEquals("Original", rows.getJSONObject(0).getString("notes"))
        assertEquals(2, kitchen.state.value.recipes.size)
        assertTrue(ui.activity.cacheDir.resolve("recipe-backups").listFiles().orEmpty().isEmpty())

        ui.onNodeWithText("Share backup").performScrollTo().performClick()
        await("Share recipe backup?")
        tap("Cancel")
        assertTrue(ui.activity.cacheDir.resolve("recipe-backups").listFiles().orEmpty().isEmpty())
        ui.onNodeWithText("Share backup").performScrollTo().performClick()
        tap("Choose app")
        await("Prepared 2 recipes for sharing.")
        val chooser = ui.runOnIdle { shadow.nextStartedActivity }
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser.action)
        val file = ui.activity.cacheDir.resolve("recipe-backups").listFiles()!!.single()
        assertEquals(2, org.json.JSONObject(file.readText()).getJSONArray("recipes").length())
        file.delete()
    }

    @Test fun backupStalePickerAndUnreadableFilesLeaveKitchenAvailable() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Sync and Storage")
        var opened = false
        ui.runOnIdle {
            kitchen.previewBackup("other") { opened = true; "[]".byteInputStream() }
            kitchen.exportBackup("other", "expired") { opened = true; java.io.ByteArrayOutputStream() }
            kitchen.previewBackup("local") { """[{"title":"Incomplete"}""".byteInputStream() }
        }
        await("Couldn’t read this file. Choose a Sous Chef JSON backup within the size limits.")
        assertTrue(!opened && !kitchen.state.value.error && kitchen.state.value.recipes.isEmpty())
        ui.runOnIdle { kitchen.saveRecipe(Recipe(title = "Soup")) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        val export = kotlinx.coroutines.runBlocking {
            assertTrue(kitchen.prepareExport("local", emptyList()) == null)
            kitchen.prepareExport("local", kitchen.state.value.recipes)
        }!!
        ui.runOnIdle {
            kitchen.exportBackup("local", "expired") { opened = true; java.io.ByteArrayOutputStream() }
            assertTrue(!opened)
            kitchen.exportBackup("local", export.id) { object : java.io.ByteArrayOutputStream() {
                override fun close() = throw java.io.IOException("provider offline")
            } }
        }
        await("Export failed. Delete any incomplete file and choose a new location.")
        ui.onNodeWithText("Import recipes").assertIsEnabled()
    }

    @Test fun alertSettingsRefreshOnReturnAndLinkToTheCorrectChannelWithoutEnablingReminders() {
        val app = ui.activity.application
        val manager = app.getSystemService(android.app.NotificationManager::class.java)!!
        val system = org.robolectric.Shadows.shadowOf(app)
        system.denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)
        ui.onNodeWithContentDescription("Settings").performClick()
        await("Needs attention · Notifications are off")
        tap("Notifications")
        ui.onNodeWithText("Allow notifications").performScrollTo().assertIsEnabled()
        ui.onNodeWithText("Keep Sous Chef open for timer alerts.", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Daily expiry reminder").assertIsOff()
        ui.onNodeWithText("App notifications").performScrollTo().performClick()
        val appIntent = system.nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, appIntent.action)
        assertEquals(app.packageName, appIntent.getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        system.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        org.robolectric.Shadows.shadowOf(manager).setNotificationsEnabled(true)
        manager.createNotificationChannel(android.app.NotificationChannel(TimerAlerts.DONE, "Finish",
            android.app.NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        manager.createNotificationChannel(android.app.NotificationChannel(ExpiryAlerts.CHANNEL, "Expiry",
            android.app.NotificationManager.IMPORTANCE_NONE))
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        await("Silent")
        ui.onNodeWithText("Allow notifications").assertDoesNotExist()
        ui.onNodeWithText("Daily expiry reminder").performScrollTo().assertIsOff().performClick()
        await("Android is blocking reminders.")
        ui.onNodeWithText("Check reminder access").performScrollTo().performClick()
        assertEquals(ExpiryAlerts.CHANNEL, system.nextStartedActivity.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID))
        ui.onNodeWithText("Finished timers").performScrollTo().performClick()
        val channel = system.nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channel.action)
        assertEquals(TimerAlerts.DONE, channel.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID))
        ui.onNodeWithText("Exact alarms").performScrollTo().performClick()
        val alarms = system.nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, alarms.action)
        assertEquals("package:${app.packageName}", alarms.dataString)
        ui.onNodeWithContentDescription("Back").performClick()
        await("Needs attention · Timer sound is off")
        assertTrue(!PantrySettings(app).remind)
    }

    @Test fun communitySafetyPreservesDraftAndOnlyUnhidesTheSelectedCommunity() {
        val config = CommunityConfig(ui.activity)
        val other = "https://other.example.org"
        config.select(other)
        config.hide(true, "cook", "Another cook")
        config.hide(false, "recipe", "Other recipe")
        config.select(COMMUNITY)
        config.hide(true, "cook", "Orchard")
        config.hide(false, "recipe", "Quince jam")
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Community").performScrollTo().performClick()
        await("Safety")
        ui.onNodeWithText("Community guidelines").performScrollTo().performClick()
        val system = org.robolectric.Shadows.shadowOf(ui.activity.application)
        val web = system.nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW, web.action)
        assertEquals(COMMUNITY_GUIDELINES, web.dataString)
        ui.onNodeWithText("Contact Sous Chef").performScrollTo().performClick()
        val mail = system.nextStartedActivity
        assertEquals(android.content.Intent.ACTION_SENDTO, mail.action)
        assertEquals("mailto:$REPORT_EMAIL", mail.dataString)
        assertTrue(mail.extras == null || mail.extras!!.isEmpty)
        val draft = "https://draft.example.org"
        ui.onNodeWithText("Custom community address").performScrollTo().performTextInput(draft)
        ui.onNodeWithText("Blocked cooks and hidden recipes").performScrollTo().performClick()
        await("Blocked and hidden")
        ui.activityRule.scenario.recreate()
        await("Blocked and hidden")
        ui.onNodeWithContentDescription("Unblock Orchard").performScrollTo().performClick()
        await("No blocked cooks")
        assertTrue(config.hidden(true).isEmpty())
        assertEquals("Quince jam", config.hidden(false)["recipe"])
        ui.onNodeWithContentDescription("Unhide Quince jam").performScrollTo().performClick()
        await("No hidden recipes")
        ui.onNodeWithContentDescription("Back").performClick()
        await("Safety")
        ui.onNodeWithText(draft).assertExists()
        assertEquals(COMMUNITY, config.origin)
        assertTrue(config.hidden(false).isEmpty())
        config.select(other)
        assertEquals("Another cook", config.hidden(true)["cook"])
        assertEquals("Other recipe", config.hidden(false)["recipe"])
    }

    @Test fun settingsPreserveNotificationChoiceAndWindow() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Notifications").performScrollTo().assertIsDisplayed().performClick()
        await("Repeat timer sound")
        ui.onNodeWithText("Lock screen countdown").assertIsOff().performScrollTo().performClick()
        ui.onNodeWithText("Repeat timer sound").assertIsOff().performScrollTo().performClick()
        ui.onNodeWithText("Daily expiry reminder").assertIsOff()
        tap("7 days")
        ui.activityRule.scenario.recreate()
        await("7 days")
        ui.onNodeWithText("7 days").assertIsSelected()
        ui.onNodeWithText("Lock screen countdown").assertIsOn().performScrollTo().performClick()
        ui.onNodeWithText("Repeat timer sound").assertIsOn().performScrollTo().performClick()
        ui.onNodeWithText("Daily expiry reminder").assertIsOff()
        ui.onNodeWithContentDescription("Back").performClick()
        tap("Community")
        await("No blocked cooks")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Welcome tour").performScrollTo().assertIsDisplayed().performClick()
        tap("Start cooking")
        tap("Continue")
        tap("Not now")
        await("Settings")
    }

    @Test fun labelScanRestoresItsPageAndCancelKeepsTheDraft() {
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onNodeWithText("Food name").performTextInput("Test oats")
        ui.onNodeWithText("Scan label").performScrollTo().performClick()
        val cache = java.io.File(ui.activity.cacheDir, "recipe-pages")
        val before = cache.list().orEmpty().toSet()
        tap("Use test label")
        await("Page 1")
        assertEquals(1, cache.list().orEmpty().toSet().minus(before).size)
        ui.activityRule.scenario.recreate()
        await("Page 1")
        ui.onAllNodesWithText("Cancel").onLast().performClick()
        await("Scan label")
        ui.onNodeWithText("Test oats").assertExists()
        assertEquals(before, cache.list().orEmpty().toSet())
        tap("Cancel")
        await("What’s in your kitchen?")
    }

    @Test fun offlineProductScanAndNutritionEstimateSurviveRecreation() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Intelligence and Lookups").performScrollTo().performClick()
        ui.onNodeWithText("Open Food Facts lookups").performScrollTo().performClick()
        ui.onNodeWithText("Open Food Facts lookups").assertIsOff()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onNodeWithText("Food name").performTextInput("Rye flour")
        ui.onNodeWithText("Scan barcode").performScrollTo().performClick()
        tap("Use test barcode")
        await("049000028911")
        ui.onNodeWithText("Look up").assertDoesNotExist()
        ui.onNodeWithText("Nutrition per 100 g").performScrollTo().performClick()
        ui.onNodeWithText("Calories").performScrollTo().performTextReplacement("-1")
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNodeWithText("Calories").performTextReplacement("320")
        ui.onNodeWithText("Fiber").performScrollTo().performTextReplacement("4.1")
        ui.activityRule.scenario.recreate()
        await("320")
        await("4.1")
        tap("Save")
        await("Rye flour")
        tap("Recipes")
        ui.onNodeWithContentDescription("Add recipe").performClick()
        tap("New recipe")
        ui.onNodeWithText("Recipe title").performTextInput("Rye loaf")
        ui.onNodeWithText("Servings").performTextReplacement("4")
        ui.onNodeWithText("One ingredient per line").performTextInput("200 g rye flour")
        ui.onNodeWithText("Add ingredient").performScrollTo().performClick()
        tap("Save")
        await("Estimated from your pantry")
        await("160")
        tap("+")
        await("160")
        recipeAction("Delete recipe")
        tap("Delete")
        await("Your recipe book")
        tap("Pantry")
        tap("Rye flour")
        ui.onNodeWithText("Delete").performScrollTo().performClick()
        ui.onNodeWithText("Remove").performScrollTo().performClick()
        await("What’s in your kitchen?")
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Intelligence and Lookups").performScrollTo().performClick()
        ui.onNodeWithText("Open Food Facts lookups").performScrollTo().performClick()
        ui.onNodeWithText("Open Food Facts lookups").assertIsOn()
    }

    @Test fun pantryCalendarSurvivesRotationAndCommitsOnlyOnConfirmation() {
        await("What’s in your kitchen?")
        ui.onNodeWithContentDescription("Add food").performClick()
        fun scrollTap(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
        fun picker() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.DatePickerDialog
        scrollTap("Add expiry date")
        scrollTap("Choose date")
        val first = ui.runOnIdle { picker().apply { updateDate(2032, 1, 29) } }
        ui.activityRule.scenario.recreate()
        ui.runOnIdle {
            val next = picker()
            assertTrue(!first.isShowing && next !== first && next.isShowing)
            assertEquals(29, next.datePicker.dayOfMonth)
            next.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        }
        val date = java.time.LocalDate.of(2032, 2, 29).expiryLabel()
        scrollTap(date)
        scrollTap("Choose date")
        ui.runOnIdle { picker().apply { updateDate(2033, 7, 1); cancel() } }
        ui.onNodeWithText(date).performScrollTo().assertIsDisplayed()
    }

    @Test fun puttingAwayRechecksAnExternalEditAfterRotationAndKeepsUnchangedDrafts() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        val oats = Food(name = "Oats", quantity = 2.toBigDecimal(), unit = "bag", shopping = true, checked = true)
        val jam = Food(name = "Jam", shopping = true, checked = true, unit = "jar")
        ui.runOnIdle { kitchen.save(oats) }
        ready()
        ui.runOnIdle { kitchen.save(jam) }
        ready()
        tap("Shopping")
        tap("Put away (2)")
        fun amount(name: String) = ui.onNodeWithContentDescription("Amount of $name")
        amount("Jam").performTextReplacement("4")
        ui.onAllNodesWithText("Add expiry date")[0].performClick()
        ui.onNodeWithText("1 week").performScrollTo().performClick()
        val date = java.time.LocalDate.now().plusDays(7)
        ui.activityRule.scenario.recreate()
        await(date.expiryLabel())
        amount("Jam").assertTextContains("4")
        // A separate connection updates the same ID without notifying Compose.
        val changed = oats.copy(quantity = 6.toBigDecimal(), note = "Another cook")
        KitchenStore(ui.activity.application).use { it.save(changed) }
        tap("Add to pantry")
        await("Cart changed")
        ui.onNodeWithText("Add to pantry").assertIsNotEnabled()
        assertEquals(setOf(changed, jam), kitchen.state.value.items.toSet())
        assertTrue(!kitchen.state.value.error)
        tap("Review changes")
        amount("Jam").assertTextContains("4")
        await(date.expiryLabel())
        amount("Oats").performScrollTo().assertTextContains("6")
        tap("Add to pantry")
        await("What do you need?")
        val after = kitchen.state.value.items
        assertEquals("4 jar", after.single { it.name == "Jam" && it.expires == date }.amount)
        assertEquals("6 bag", after.single { it.name == "Oats" && it.note == "Another cook" }.amount)
        assertTrue(after.none { it.shopping })
    }

    @Test fun groceriesSurviveRecreationAndMoveIntoTheFridge() {
        tap("Shopping")
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Add to list").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Add to list").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Milk")
        ui.onAllNodes(hasSetTextAction())[1].performTextReplacement("2")
        ui.onAllNodes(hasSetTextAction())[2].performTextReplacement("L")
        ui.onNodeWithText("Fridge").assertIsSelected()
        tap("Save")
        await("2 L")
        ui.activityRule.scenario.recreate()
        await("Milk")
        ui.onNode(isToggleable()).performClick()
        tap("Put away (1)")
        await("Add to pantry")
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement("4")
        tap("Cancel")
        await("1 of 1 bought")
        tap("Put away (1)")
        await("Add to pantry")
        ui.activityRule.scenario.recreate()
        await("2")
        tap("Add to pantry")
        await("What do you need?")
        tap("Pantry")
        await("Milk")
        ui.onNodeWithText("Freezer · 0").performScrollTo().performClick()
        await("Nothing in the freezer")
        tap("Show all")
        tap("Milk")
        ui.onNodeWithText("2").assertExists()
        ui.onNodeWithText("Copy to shopping list").performScrollTo().performClick()
        await("0 of 1 bought")
        tap("Pantry")
        tap("Milk")
        ui.onNodeWithText("Delete").performScrollTo().performClick()
        ui.onNodeWithText("Remove").performScrollTo().performClick()
        await("What’s in your kitchen?")
        tap("Shopping")
        tap("Milk")
        ui.onNodeWithText("Delete").performScrollTo().performClick()
        ui.onNodeWithText("Remove").performScrollTo().performClick()
        await("What do you need?")
        ui.onNodeWithContentDescription("Dismiss undo").assertDoesNotExist()
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Connect with iCloud").assertExists()
        ui.onNodeWithText("Open CloudKit test").assertExists()
    }

    private fun quickAdd(line: String, count: Int) {
        ui.onNode(hasSetTextAction()).performTextReplacement(line)
        tap("Add")
        await("0 of $count bought")
    }

    private fun enableUndo() {
        ui.onNodeWithContentDescription("Settings").performClick()
        val button = ui.onNodeWithText("Undo button after deleting")
        button.performScrollTo().assertIsOff().performClick()
        button.assertIsOn()
        ui.onNodeWithContentDescription("Back").performClick()
    }

    @Test fun shakeRestoresOnlyAfterConfirmationAndStopsListeningWhenPaused() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val sensors = org.robolectric.Shadows.shadowOf(ui.activity.getSystemService(android.hardware.SensorManager::class.java))
        val sensor = org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_ACCELEROMETER)
        sensors.addSensor(sensor)
        val before = sensors.listeners.toSet()
        val row = Food(name = "Basil")
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.undo.listen(true); kitchen.save(row) }
        ready()
        assertEquals(before, sensors.listeners.toSet())
        ui.runOnIdle { kitchen.delete(row) }
        ready()
        val active = (sensors.listeners.toSet() - before).single()
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        assertEquals(false, sensors.hasListener(active))
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.waitForIdle()
        fun shake() = ui.runOnIdle {
            for ((i, x) in listOf(0f, 28f, -28f, 28f, -28f).withIndex()) {
                val event = org.robolectric.shadows.SensorEventBuilder.newBuilder()
                    .setSensor(sensor).setValues(floatArrayOf(x, 0f, 9.8f))
                    .setTimestamp(100_000_000L * i).build()
                sensors.sendSensorEventToListeners(event)
            }
        }
        shake()
        await("Bring back Basil?")
        tap("Cancel")
        await("What’s in your kitchen?")
        shake()
        tap("Undo delete")
        await("Basil")
        ready()
        assertEquals(before, sensors.listeners.toSet())
        ui.runOnIdle { kitchen.undo.listen(false); kitchen.delete(row) }
        ready()
        await("What’s in your kitchen?")
    }

    @Test fun pantryButtonTimesOutAndUndoRestoresRecipeWithScheduledMeal() {
        enableUndo()
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val row = Food(name = "Basil")
        val recipe = Recipe(title = "Weekend bread")
        val meal = PlannedMeal(recipe.id, java.time.LocalDate.now())
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(row) }
        ready()
        ui.runOnIdle { kitchen.delete(row) }
        await("Deleted Basil")
        ui.mainClock.advanceTimeBy(5500)
        ui.onNodeWithText("Undo").assertDoesNotExist()
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.commitMeal("local", null, meal) }
        ready()
        val saved = kitchen.state.value.meals.single { it.id == meal.id }
        tap("Recipes")
        tap("Weekend bread")
        recipeAction("Delete recipe")
        await("This removes the recipe from your kitchen. One linked meal will also be removed.")
        tap("Cancel")
        assertEquals(saved, kitchen.state.value.meals.single())
        recipeAction("Delete recipe")
        tap("Delete")
        await("Deleted Weekend bread")
        assertEquals(0, kitchen.state.value.meals.size)
        tap("Undo")
        await("Weekend bread")
        assertEquals(listOf(saved), kitchen.state.value.meals)
        ui.onNodeWithText("Undo").assertDoesNotExist()
        ui.runOnIdle { kitchen.undo.showButton(false); kitchen.removeRecipe(kitchen.state.value.recipes.single { it.id == recipe.id }) {} }
        ready()
    }

    @Test fun pantrySwipeAndLongPressPreserveExpiredFoodOutcomeAndUndo() {
        enableUndo()
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val row = Food(name = "Avocados", expires = java.time.LocalDate.now().minusDays(1))
        ui.runOnIdle { kitchen.save(row) }
        await(row.name)
        ui.onNodeWithTag("soon-${row.id}").performTouchInput { swipeLeft() }
        await("What happened to Avocados?")
        tap("Cancel")
        ui.onNodeWithTag("stock-${row.id}").performScrollTo().performTouchInput { longClick() }
        tap("Delete")
        tap("Thrown away")
        await("Out")
        assertEquals(true, kitchen.state.value.outcomes.any { it.name == row.name && it.wasted })
        ui.onNodeWithText("Undo").assertDoesNotExist()
        ui.onNodeWithText(row.name).performTouchInput { swipeLeft() }
        await("Deleted Avocados")
        tap("Undo")
        await(row.name)
        await("Out")
        ui.onNodeWithText(row.name).performTouchInput { swipeRight() }
        await("1 each")
        ui.runOnIdle {
            kitchen.undo.showButton(false)
            kitchen.delete(kitchen.state.value.items.single { it.id == row.id })
        }
        await("What’s in your kitchen?")
    }

    private fun dragMeal(source: String, target: String) {
        val from = ui.onNodeWithTag(source)
        val destination = ui.onNodeWithTag(target).fetchSemanticsNode().boundsInRoot.center -
            from.fetchSemanticsNode().boundsInRoot.topLeft
        from.performTouchInput {
            down(center)
            moveTo(center, 700L)
            moveTo(destination, 100L)
            up()
        }
        ui.waitForIdle()
    }

    @Config(sdk = [34], qualifiers = "w1024dp-h1060dp")
    @Test fun widePlanDropsRecipeAcrossPanesAndMovesWithoutCopying() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Plan demo", servings = 3, ingredients = listOf(Ingredient("Lime")))
        val day = MealPlanner.start(java.time.LocalDate.now())
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        tap("Cook")
        await("0 of 21 meals")
        val lunch = "planWell-$day-lunch"
        val dinner = "planWell-${day.plusDays(2)}-dinner"
        dragMeal("planRecipe-${recipe.id}", lunch)
        ready()
        val meal = kitchen.state.value.meals.single()
        assertEquals(3, meal.servings)
        assertEquals(MealSlot.Lunch, meal.slot)
        dragMeal(lunch, dinner)
        ready()
        val moved = kitchen.state.value.meals.single()
        assertEquals(meal.id, moved.id)
        assertEquals(day.plusDays(2), moved.day)
        assertEquals(MealSlot.Dinner, moved.slot)
        ui.onNodeWithTag(dinner).performClick()
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        await("1 of 21 meals")
        ui.runOnIdle { kitchen.removeRecipe(kitchen.state.value.recipes.single { it.id == recipe.id }) {} }
        ready()
    }

    @Test fun widgetLinksOpenMatchingFiltersAndRejectStaleRecipeScope() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Shortcut soup", ingredients = listOf(Ingredient("Peas")))
        val food = Food(name = "Peas", expires = java.time.LocalDate.now().plusDays(1))
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        fun open(link: KitchenLink, id: String? = null, scope: String = "local") {
            ui.runOnIdle {
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                    ui.activity, link.intent(ui.activity, id).putExtra(KitchenRequest.SCOPE, scope))
            }
            ui.waitForIdle()
        }
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.save(food) }
        ready()
        open(KitchenLink.UseSoon)
        ui.onNodeWithText("Use soon · 1").assertIsSelected()
        open(KitchenLink.UseItUp)
        await("Uses food that expires soon")
        open(KitchenLink.Shopping)
        await("What do you need?")
        open(KitchenLink.Recipe, recipe.id, "former-kitchen")
        await("What do you need?")
        open(KitchenLink.Recipe, recipe.id)
        ui.onNodeWithContentDescription("Back to recipes").assertExists()
        open(KitchenLink.AddShopping)
        ui.onNodeWithText("Food name").performTextInput("Draft")
        open(KitchenLink.Import)
        ui.onNodeWithText("Draft").assertExists()
        tap("Cancel")
        await("Recipe text")
        ui.runOnIdle { kitchen.removeRecipe(kitchen.state.value.recipes.single { it.id == recipe.id }) {} }
        ready()
        ui.runOnIdle { kitchen.delete(food) }
        ready()
    }

    @Test fun phonePlanPreservesDraftUntilDismissedAndPickerAddsToChosenWeek() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Picker demo", servings = 3)
        val day = MealPlanner.start(java.time.LocalDate.now()).plusWeeks(1)
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onNodeWithText("Food name").performTextInput("Keep draft")
        fun link(uri: String) = ui.runOnIdle {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity,
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)))
        }
        link("souschef://plan?add=1")
        assertEquals(null, kitchen.navigation.value)
        link("souschef://plan")
        ui.onNodeWithText("Keep draft").assertExists()
        tap("Cancel")
        tap("Grid")
        ui.onNodeWithContentDescription("Next week").performClick()
        val lunch = "planWell-$day-lunch"
        ui.onNodeWithTag(lunch).performClick()
        ui.onNodeWithText("Find a recipe").performTextInput("pick")
        ui.onAllNodesWithText(recipe.title).onLast().performClick()
        ready()
        await("1 of 21 meals")
        val meal = kitchen.state.value.meals.single()
        assertEquals(day, meal.day)
        assertEquals(MealSlot.Lunch, meal.slot)
        assertEquals(3, meal.servings)
        ui.onNodeWithTag(lunch).performClick()
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        await("Next week")
        ui.activityRule.scenario.recreate()
        await("1 of 21 meals")
        ui.onNodeWithTag(lunch).performTouchInput { longClick() }
        tap("Add another meal")
        ui.onAllNodesWithText(recipe.title).onLast().performClick()
        ready()
        assertEquals(2, kitchen.state.value.meals.size)
        ui.onNodeWithTag(lunch).performClick()
        ui.onAllNodesWithText("Edit meal").assertCountEquals(2)
        tap("Done")
        ui.runOnIdle { kitchen.removeRecipe(kitchen.state.value.recipes.single { it.id == recipe.id }) {} }
        ready()
    }

    private fun openPlannedMeal(): Pair<Kitchen, PlannedMeal> {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Lentil stew", servings = 2)
        val meal = PlannedMeal(recipe.id, MealPlanner.start(java.time.LocalDate.now()), servings = 2)
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.commitMeal("local", null, meal) }
        ready()
        tap("Cook")
        tap("This week’s plan")
        tap("Edit meal")
        await("Meal notes")
        return kitchen to kitchen.state.value.meals.single()
    }

    @Test fun plannedMealCalendarAndNotesSurviveRotationAndAnotherCookMovingDinner() {
        val (kitchen, original) = openPlannedMeal()
        val format = java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
        fun picker() = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.DatePickerDialog
        val tomorrow = original.day.plusDays(1)
        ui.onNodeWithText("Meal notes").performScrollTo().performTextReplacement("Fresh herbs")
        ui.onNodeWithText(original.day.format(format)).performScrollTo().performClick()
        val first = ui.runOnIdle {
            picker().apply { updateDate(tomorrow.year, tomorrow.monthValue - 1, tomorrow.dayOfMonth) }
        }
        ui.activityRule.scenario.recreate()
        ui.runOnIdle {
            val next = picker()
            assertTrue(!first.isShowing && next !== first && next.isShowing)
            assertEquals(tomorrow.dayOfMonth, next.datePicker.dayOfMonth)
            next.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        }
        await(tomorrow.format(format))
        val moved = original.copy(slot = MealSlot.Lunch, servings = 4)
        KitchenStore(ui.activity.application).use { it.saveMeal(moved) }
        tap("Save")
        await("Review changes")
        ui.onNodeWithText("Keep editing").performScrollTo().performClick()
        await("Fresh herbs")
        ui.activityRule.scenario.recreate()
        tap("Save")
        await("Review changes")
        ui.onNodeWithText("Use household changes").performScrollTo().performClick()
        await("Lunch · Serves 4")
        val result = kitchen.state.value.meals.single()
        assertEquals(moved.copy(note = "Fresh herbs", updatedAt = result.updatedAt), result)
    }

    @Test fun favoritePreservesAnotherCooksTimestampAndCannotRecreateADeletedRecipe() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val dish = Recipe(title = "Toast")
        ui.runOnIdle { kitchen.saveRecipe(dish) }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        tap("Recipes")
        tap(dish.title)
        val cooked = dish.copy(title = "Rye toast", notes = "Extra crisp", lastCookedAt = System.currentTimeMillis())
        KitchenStore(ui.activity.application).use { it.saveRecipe(cooked) }
        ui.onNodeWithContentDescription("Favorite Toast").performClick()
        ready()
        val latest = kitchen.state.value.recipes.single()
        assertEquals(cooked.copy(favorited = true, updatedAt = latest.updatedAt), latest)
        ui.runOnIdle { kitchen.favorite("other", latest.id, false) }
        ready()
        assertEquals(latest, kitchen.state.value.recipes.single())
        KitchenStore(ui.activity.application).use { it.removeRecipe(dish.id) }
        ui.onNodeWithContentDescription("Unfavorite Rye toast").performClick()
        tap("OK")
        await("Your recipe book")
        assertTrue(!kitchen.state.value.error && kitchen.state.value.recipes.isEmpty())
    }

    @Test fun cookingReviewReloadsAnotherSessionAndDoesNotReviveADeletedRecipe() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Toast", steps = listOf(RecipeStep("Toast the bread.")))
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        ui.runOnIdle { kitchen.session(CookSession(recipe.id, 1.0, page = 2)) }
        ready()
        await("Update my pantry")
        val timer = CookTimer("Rest", 900)
        val newer = kitchen.state.value.session!!.copy(page = 1).add(timer)
        KitchenStore(ui.activity.application).use { it.updateSession(newer) }
        tap("Update my pantry")
        tap("OK")
        await("Toast the bread.")
        ready()
        assertEquals(newer, kitchen.state.value.session)
        assertEquals(null, kitchen.state.value.recipes.single().lastCookedAt)
        assertTrue(!kitchen.state.value.error)
        KitchenStore(ui.activity.application).use { it.removeRecipe(recipe.id) }
        ui.onNodeWithContentDescription("Close").performClick()
        tap("OK")
        await("What’s in your kitchen?")
        assertTrue(!kitchen.state.value.error && kitchen.state.value.recipes.isEmpty())
        assertEquals(null, kitchen.state.value.session)
    }

    @Test fun plannedMealFromRecipeRequiresAFutureOrCurrentDayAndAnExistingRecipe() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Lentil stew", servings = 80)
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        tap("Recipes")
        tap(recipe.title)
        recipeAction("Add to Plan")
        await("Add meal")
        val today = java.time.LocalDate.now()
        val format = java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
        ui.onNodeWithText(today.format(format)).performScrollTo().performClick()
        ui.runOnIdle {
            val picker = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.DatePickerDialog
            assertEquals(today, java.time.Instant.ofEpochMilli(picker.datePicker.minDate)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate())
            picker.updateDate(today.year + 1, 0, 1)
            picker.cancel()
        }
        await(today.format(format))
        ui.onNodeWithText("48").assertExists()
        ui.onNodeWithContentDescription("Increase Servings").assertIsNotEnabled()
        KitchenStore(ui.activity.application).use { it.removeRecipe(recipe.id) }
        tap("Add meal")
        tap("OK")
        ui.onNodeWithText("Meal notes").assertDoesNotExist()
        assertTrue(kitchen.state.value.meals.isEmpty())
        assertTrue(kitchen.state.value.recipes.isEmpty())
    }

    @Test fun plannedMealRemovedDuringEditingClosesAndNeverReturnsOnSave() {
        val (kitchen, original) = openPlannedMeal()
        KitchenStore(ui.activity.application).use { it.deleteMeal(original) }
        tap("Save")
        tap("OK")
        await("No meals left to shop for")
        ui.onNodeWithText("Meal notes").assertDoesNotExist()
        ui.onNodeWithText("Edit meal").assertDoesNotExist()
        assertTrue(!kitchen.mealEditorOpen.value && kitchen.state.value.meals.isEmpty())
        KitchenStore(ui.activity.application).use { assertTrue(it.meals().isEmpty()) }
    }

    @Test fun plannedMealMarksCookedWithDraftAndPreservesExistingCookTime() {
        val (kitchen, original) = openPlannedMeal()
        ui.onNodeWithText("Meal notes").performScrollTo().performTextReplacement("Save half")
        KitchenStore(ui.activity.application).use { it.saveMeal(original.copy(cookedAt = 123L)) }
        ui.onNodeWithText("Save and mark cooked without using stock").performScrollTo().performClick()
        await("No meals left to shop for")
        val result = kitchen.state.value.meals.single()
        assertEquals(123L, result.cookedAt)
        assertEquals("Save half", result.note)
        assertTrue(kitchen.state.value.items.isEmpty())
    }

    @Test fun quickRecipeAndMealActionsRestoreTheLatestSlotAndServingCount() {
        enableUndo()
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Test rice")
        val meal = PlannedMeal(recipe.id, MealPlanner.start(java.time.LocalDate.now()), servings = 2)
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.commitMeal("local", null, meal) }
        ready()
        tap("Cook")
        tap("This week’s plan")
        await(recipe.title)
        ui.onNodeWithText(recipe.title).performTouchInput { longClick() }
        tap("Move to Lunch")
        await("Lunch · Serves 2")
        ui.onNodeWithText(recipe.title).performTouchInput { longClick() }
        tap("More servings")
        await("Lunch · Serves 3")
        ui.onNodeWithText(recipe.title).performTouchInput { swipeLeft() }
        await("Deleted the planned meal")
        tap("Undo")
        await("Lunch · Serves 3")
        ui.onNodeWithContentDescription("Back to Cook").performClick()
        tap("Recipes")
        await(recipe.title)
        ui.onNodeWithText(recipe.title).performTouchInput { longClick() }
        tap("Favorite")
        ready()
        assertEquals(true, kitchen.state.value.recipes.single { it.id == recipe.id }.favorited)
        ui.onNodeWithText(recipe.title).performTouchInput { longClick() }
        tap("Delete")
        await("Deleted Test rice")
        assertEquals(false, kitchen.state.value.meals.any { it.id == meal.id })
        ui.runOnIdle { kitchen.undo.showButton(false) }
    }

    private val insightRecipes = mutableListOf<Recipe>()
    private var insightFood: Food? = null

    @org.junit.After fun clearInsights() {
        val food = insightFood ?: return
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        insightRecipes.forEach { recipe ->
            val saved = kitchen.state.value.recipes.find { it.id == recipe.id } ?: return@forEach
            ui.runOnIdle { kitchen.removeRecipe(saved) {} }
            ready()
            assertEquals(false, kitchen.state.value.recipes.any { it.id == recipe.id })
        }
        ui.runOnIdle { kitchen.delete(food) }
        ready()
    }

    private fun prepareInsights() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val today = java.time.LocalDate.now()
        val berries = Food(name = "Garden berries", expires = today.plusDays(1), place = Place.Fridge)
        val recipe = Recipe(title = "Fruit bowl", ingredients = listOf(Ingredient(berries.name)),
            totalTimeMinutes = 10, tags = listOf("snack"))
        val missing = Recipe(title = "Onion tart", ingredients = listOf(Ingredient("Onions")))
        insightFood = berries
        insightRecipes += listOf(recipe, missing)
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ready()
        ui.runOnIdle { kitchen.save(berries) }
        ready()
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.saveRecipe(missing) }
        ready()
        ui.runOnIdle { kitchen.commitMeal("local", null, PlannedMeal(recipe.id, today.minusDays(10))) }
        ready()
    }

    @Test fun pantryAndLibraryGlanceFilterOpenAndSurviveRecreation() {
        prepareInsights()
        fun glance() = ui.onNodeWithContentDescription("At a glance").performClick()
        fun dialog(text: String) = ui.onNode(hasText(text) and hasAnyAncestor(isDialog()))
        glance()
        await("0% fresh")
        ui.activityRule.scenario.recreate()
        await("Tomorrow")
        dialog("Garden berries").performScrollTo().performClick()
        await("Food name")
        tap("Cancel")
        glance()
        dialog("Fridge · 1").performClick()
        ui.onNodeWithText("Fridge · 1").assertIsSelected()
        tap("Recipes")
        glance()
        tap("almost there")
        await("Almost there")
        ui.onNodeWithText("Onion tart").assertExists()
        ui.onNodeWithText("Fruit bowl").assertDoesNotExist()
        ui.activityRule.scenario.recreate()
        await("Almost there")
        tap("Almost there")
        await("Fruit bowl")
        glance()
        tap("use food expiring soon")
        await("Uses food expiring soon")
        ui.onNodeWithText("Onion tart").assertDoesNotExist()
        glance()
        dialog("This week").performScrollTo().performClick()
        await("Plan or cook a recipe and it shows up here.")
        dialog("This month").performScrollTo().performClick()
        dialog("Show all 1 popular").performScrollTo().performClick()
        await("Popular")
        glance()
        dialog("Fruit bowl").performScrollTo().performClick()
        awaitRecipe()
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        await("Popular")
        tap("Popular")
        await("Onion tart")
    }

    @Config(sdk = [34], qualifiers = "w1024dp-h900dp")
    @Test fun tabletGlancePersistsBesideRecipeDetailsAndFiltersTheGrid() {
        prepareInsights()
        await("0% fresh")
        tap("Recipes")
        await("Show all 1 popular")
        ui.onNodeWithText("Show all 1 popular").performScrollTo().performClick()
        ui.onNodeWithText("Onion tart").assertDoesNotExist()
        ui.onAllNodesWithText("Fruit bowl").onFirst().performScrollTo().performClick()
        awaitRecipe()
        await("At a glance")
        ui.onNodeWithText("almost there").performScrollTo().performClick()
        await("Onion tart")
        recipeActions().assertDoesNotExist()
        ui.onNodeWithText("Almost there").assertIsSelected()
    }

    @Test fun shoppingRemovalCannotRetargetAfterHouseholdEditsOrRotation() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val bread = Food(name = "Bakery loaf", shopping = true)
        val milk = Food(name = "Goat milk", shopping = true, checked = true)
        fun save(row: Food) {
            ui.runOnIdle { kitchen.save(row) }
            ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        }
        fun actions() = ui.onNodeWithContentDescription("Shopping actions").performClick()
        save(bread)
        save(milk)
        tap("Shopping")
        actions()
        tap("Select items")
        tap(bread.name)
        tap("Delete (1)")
        await("Delete 1 item?")
        val changed = bread.copy(note = "Please get two")
        save(changed)
        await("Shopping list changed")
        ui.onNodeWithText("Delete").assertDoesNotExist()
        tap("Back to list")
        tap("Done")
        actions()
        tap("Clear list")
        await("Clear all 2 items from your list?")
        ui.activityRule.scenario.recreate()
        await("1 of 2 bought")
        ui.onNodeWithText("Clear all 2 items from your list?").assertDoesNotExist()
        // A change outside the scope of Clear checked must not invalidate it.
        actions()
        tap("Clear checked")
        await("Remove 1 checked item?")
        val revised = changed.copy(quantity = 2.toBigDecimal())
        save(revised)
        tap("Clear checked")
        await("0 of 1 bought")
        assertEquals(listOf(revised), kitchen.state.value.items)
        actions()
        tap("Clear list")
        tap("Clear list")
        await("What do you need?")
    }

    @Test fun shoppingCartBulkDeleteUndoAndAisleFiltering() {
        enableUndo()
        tap("Shopping")
        await("What do you need?")
        quickAdd("2 cups milk", 1)
        quickAdd("Apples", 2)
        ui.onNodeWithText("Apples").performTouchInput { swipeLeft() }
        await("0 of 1 bought")
        tap("Undo")
        await("0 of 2 bought")
        fun actions() = ui.onNodeWithContentDescription("Shopping actions").performClick()
        actions()
        tap("At a glance")
        ui.onNodeWithContentDescription("Dairy, 1 item").performScrollTo().performClick()
        await("Showing Dairy")
        ui.onNodeWithText("Apples").assertDoesNotExist()
        ui.onNodeWithContentDescription("Bought milk").performClick()
        await("In the cart · 1")
        await("Apples")
        actions()
        tap("Clear checked")
        tap("Cancel")
        await("1 of 2 bought")
        actions()
        tap("Clear checked")
        tap("Clear checked")
        await("0 of 1 bought")
        ui.activityRule.scenario.recreate()
        tap("Undo")
        await("1 of 2 bought")
        actions()
        tap("Select items")
        tap("Apples")
        ui.activityRule.scenario.recreate()
        tap("Delete (1)")
        tap("Delete")
        await("1 of 1 bought")
        tap("Undo")
        await("1 of 2 bought")
        actions()
        tap("Select items")
        tap("Select All")
        tap("Delete (2)")
        tap("Delete")
        await("What do you need?")
        ui.onNodeWithContentDescription("Dismiss undo").performClick()
        ui.onNodeWithText("Undo").assertDoesNotExist()
        ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java].undo.showButton(false) }
    }

    @Config(sdk = [34], qualifiers = "w820dp-h1180dp")
    @Test fun tabletShowsShoppingInsightsAlongsideGroceries() {
        tap("Shopping")
        await("At a glance")
        quickAdd("frozen spinach", 1)
        // The grocery count can arrive before the adjacent recipe projection.
        // Check both panes and the cleared draft before typing the second row.
        await("more recipes to cook")
        ui.onNodeWithText("more recipes to cook").assertTextContains("0")
        ui.onNodeWithContentDescription("Frozen, 1 item").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).assertTextContains("")
        quickAdd("Juice", 2)
        val frozen = ui.onNodeWithContentDescription("Frozen, 1 item")
        frozen.assertIsNotSelected().performClick()
        await("Showing Frozen")
        frozen.assertIsSelected()
        ui.onNodeWithText("Juice").assertDoesNotExist()
        ui.onNodeWithTag("aislesShowAll").performClick()
        await("Juice")
        frozen.assertIsNotSelected().performClick()
        ui.onNodeWithTag("listShowAll").performClick()
        await("Juice")
        ui.onNodeWithContentDescription("Shopping actions").performClick()
        tap("Select items")
        frozen.assertIsNotEnabled()
        tap("Select All")
        ui.onNodeWithText("Delete (2)").assertIsEnabled()
        tap("Done")
        frozen.assertIsEnabled()
        ui.onNodeWithContentDescription("Shopping actions").performClick()
        tap("Clear list")
        tap("Clear list")
        await("What do you need?")
    }

    @Test fun emptyRecipeActionsOpenTheChosenModeAndKeepItAcrossRotation() {
        tap("Recipes")
        tap("Import from a link")
        await("Recipe link")
        ui.activityRule.scenario.recreate()
        await("Recipe link")
        tap("Cancel")
        tap("Scan a cookbook page")
        await("Photos")
        tap("Cancel")
        tap("Paste a recipe")
        await("Recipe text")
        tap("Cancel")
        tap("Write one")
        await("New recipe")
        tap("Cancel")
        await("Your recipe book")
    }

    @Test fun importReviewReturnsToInputAndSavesOnceAfterRotation() {
        tap("Recipes")
        ui.onNodeWithContentDescription("Add recipe").performClick()
        tap("Paste recipe text")
        val source = "Tea bread\nServes 3\nIngredients\n2 cups flour\nMethod\nMix flour.\nBake."
        ui.onNode(hasSetTextAction()).performTextReplacement(source)
        tap("Review recipe")
        await("2 cups flour")
        tap("Cancel")
        ui.activityRule.scenario.recreate()
        tap("Keep editing")
        await("2 cups flour")
        tap("Cancel")
        tap("Discard recipe")
        await(source)
        tap("Review recipe")
        await("Tea bread")
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement("Edited bread")
        ui.activityRule.scenario.recreate()
        await("Edited bread")
        tap("Save")
        // Both title and instructions are already visible in the draft.
        // Wait for the saved detail screen before inspecting the commit.
        awaitRecipe()
        KitchenStore(ui.activity.application).use { store ->
            val saved = store.recipes().single()
            assertEquals("Edited bread", saved.title)
            assertEquals("Bake.", saved.steps.last().text)
        }
        ui.onNodeWithText("Bake.").assertExists()
        ui.onNodeWithText("Edited bread").assertExists()
        recipeAction("Delete recipe")
        tap("Delete")
        await("Your recipe book")
    }

    @Test fun incomingCommunityRecipeWaitsForDraftAndGuidelinesWithoutImporting() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved mango")
        val url = "https://souschefkitchen.app/r/Pie_42"
        dispatch(android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "Pear pie\n$url?source=phone"))
        ui.onNodeWithText("Unsaved mango").assertExists()
        assertEquals("local", kitchen.navigation.value?.kitchen)
        assertEquals(null, kitchen.linkedRecipe.value)
        tap("Cancel")
        await("Browse without an account")
        ui.activityRule.scenario.recreate()
        await("Browse without an account")
        assertEquals("Pie_42", kitchen.linkedRecipe.value?.publication)
        dispatch(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url + "b")))
        ui.waitForIdle()
        assertEquals("Pie_42b", kitchen.linkedRecipe.value?.publication)
        assertTrue(!kitchen.communityConfig.accepted(COMMUNITY))
        assertTrue(kitchen.incomingRecipes.isEmpty())
        KitchenStore(ui.activity).use { assertEquals(null, it.nextImport()) }
    }

    @Test fun incomingCommunityRecipeNeverSilentlySwitchesACustomService() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val custom = "https://other.example.org"
        kitchen.communityConfig.select(custom)
        dispatch(android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://souschefkitchen.app/r/private")))
        await("Different Community")
        tap("Dismiss")
        ui.waitForIdle()
        assertEquals(null, kitchen.linkedRecipe.value)
        assertEquals(custom, kitchen.communityConfig.origin)
        assertTrue(!kitchen.communityConfig.accepted(custom))
        assertTrue(kitchen.incomingRecipes.isEmpty())
    }

    @Test fun incomingHouseholdLinkWaitsForDraftSurvivesRotationAndNeverEntersRecipeInbox() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved mango")
        val code = "Test_Cook-19"
        val link = "https://souschefkitchen.app/join#$code"
        fun send(text: String) = dispatch(android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text))
        send("Join my kitchen in Sous Chef. Open this on your iPhone, iPad or Mac: $link")
        send(link)
        send(link + "other")
        ui.onNodeWithText("Household invitation").assertDoesNotExist()
        ui.onNodeWithText("Unsaved mango").assertExists()
        tap("Cancel")
        await("Household invitation")
        ui.activityRule.scenario.recreate()
        await("Review in Chrome")
        assertEquals(code, kitchen.invitation.value?.code)
        ui.onNodeWithText(code, substring = true).assertDoesNotExist()
        tap("Cancel")
        ui.waitForIdle()
        assertEquals(null, kitchen.invitation.value)
        send(link + "?bad")
        ui.onNodeWithText("Household invitation").assertDoesNotExist()
        dispatch(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link)))
        await("Household invitation")
        tap("Cancel")
        ui.waitForIdle()
        assertEquals(null, kitchen.state.value.sharedRecipe)
        assertEquals("local", kitchen.state.value.selected)
        assertTrue(kitchen.incomingRecipes.isEmpty())
        KitchenStore(ui.activity).use { assertEquals(null, it.nextImport()) }
    }

    @Test fun incomingInvitationRetrySurvivesRotationAndHonorsDismissalAndCancellation() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#Test_Cook-19"))
        fun failure(reason: String) {
            val messages = TabMessages { error("No invitation should leave the phone") }
            messages.fail(reason)
            ui.runOnIdle {
                kitchen.exchange(TabExchange(CloudSite.Development, null, messages, invitation = invite))
            }
            ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        }
        ui.runOnIdle { kitchen.publicationOpen.value = true }
        failure("SITE_UNAVAILABLE")
        ui.onNodeWithText("Household invitation").assertDoesNotExist()
        ui.runOnIdle { kitchen.publicationOpen.value = false }
        await("Try again")
        ui.activityRule.scenario.recreate()
        await("Try again")
        assertEquals(invite.code, kitchen.invitation.value?.code)
        ui.onNodeWithText(invite.code, substring = true).assertDoesNotExist()
        tap("Cancel")
        ui.waitForIdle()
        assertEquals(null, kitchen.invitation.value)
        failure("CANCELLED")
        assertEquals(null, kitchen.invitation.value)
        ui.onNodeWithText("Household invitation").assertDoesNotExist()
        assertEquals("local", kitchen.state.value.selected)
    }

    @Test fun incomingJoinChoiceOffersReviewOnlyAndNeverCopiesWithoutConfirmation() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val own = Food(name = "Local apples")
        val shared = Food(name = "Shared berries")
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        fun channel(review: Boolean) = object : HouseholdConnection {
            override val reviewLocal = review
            override fun open() = object : CloudGateway {
                override val key = key
                override fun snapshot() = mapOf(shared.id to CloudRecords.food(shared).copy(tag = "owner"))
                override fun commit(operations: List<CloudOperation>) = error("No automatic copy")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(own) }
        ready()
        ui.runOnIdle { kitchen.exchange(channel(false)) }
        ready()
        assertEquals(key, kitchen.currentHousehold)
        assertEquals(null, kitchen.transferReview.value)
        assertEquals(shared.id, kitchen.state.value.items.single().id)
        ui.runOnIdle { kitchen.useLocal() }
        ready()
        assertEquals(own.id, kitchen.state.value.items.single().id)
        ui.runOnIdle { kitchen.exchange(channel(true)) }
        await("Bring my kitchen along?")
        tap("Review items")
        await("Local apples · 1 each")
        tap("Start fresh with theirs")
        ready()
        assertEquals(0, kitchen.state.value.pending)
        assertEquals(shared.id, kitchen.state.value.items.single().id)
        KitchenStore(ui.activity).use { assertEquals(own.id, it.items().single().id) }
    }

    @Test fun incomingInvitationRequiresSwitchAndKeepsExistingHouseholdChanges() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val member = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val food = Food(name = "Member pears")
        val channel = object : HouseholdConnection {
            override fun open() = object : CloudGateway {
                override val key = member
                override fun snapshot() = mapOf(food.id to CloudRecords.food(food).copy(tag = "remote"))
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.exchange(channel) }
        ready()
        ui.runOnIdle { kitchen.save(food.copy(note = "Phone only")) }
        ready()
        assertEquals(1, kitchen.state.value.pending)
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        val url = android.net.Uri.parse("https://souschefkitchen.app/join#Kitchen_123")
        fun invite() = dispatch(android.content.Intent(android.content.Intent.ACTION_VIEW, url))
        invite()
        await("Household invitation")
        ui.onNodeWithText("Review in Chrome").assertDoesNotExist()
        tap("Cancel")
        assertEquals(member, kitchen.currentHousehold)
        assertEquals(1, kitchen.state.value.pending)
        invite()
        await("Household invitation")
        ui.onNode(hasText("Switch to local kitchen") and hasAnyAncestor(isDialog())).performClick()
        await("Review in Chrome")
        assertEquals("local", kitchen.state.value.selected)
        assertTrue(kitchen.state.value.items.isEmpty())
        tap("Cancel")
        KitchenStore(ui.activity, member).use {
            assertEquals("Phone only", it.items().single().note)
            assertEquals(1, CloudSync(it, Placement(ui.activity.assets)).pending())
        }
    }

    @Test fun incomingSavedPageWaitsForTheMealDraftAndOpensOffline() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val meal = Recipe(title = "Breakfast rolls")
        val saved = Recipe(title = "Apple pie", sourceURL = "https://example.org/pie?dish=1")
        for (recipe in listOf(meal, saved)) {
            ui.runOnIdle { kitchen.saveRecipe(recipe) }
            ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        }
        tap("Recipes")
        tap(meal.title)
        recipeAction("Add to Plan")
        await("Meal notes")
        ui.onNodeWithText("Meal notes").performScrollTo().performTextReplacement("For Saturday")
        val link = "http://www.example.org/pie/?dish=1&utm_source=mail#top"
        dispatch(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/uri-list").apply {
            clipData = android.content.ClipData.newRawUri("Recipe", android.net.Uri.parse(link))
        })
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.sharedRecipe?.text == link }
        ui.activityRule.scenario.recreate()
        await("For Saturday")
        tap("Add meal")
        await(saved.title)
        awaitRecipe()
        assertEquals("For Saturday", kitchen.state.value.meals.single().note)
        assertEquals(null, kitchen.state.value.sharedRecipe)
        assertEquals(2, kitchen.state.value.recipes.size)
    }

    @Test fun incomingRecipesWaitForSettingsAndCannotCrossKitchens() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Companion server")
        await("Server address")
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.serverStatus.value.loaded && !kitchen.state.value.busy }
        ui.onAllNodes(hasSetTextAction())[1].performTextReplacement("fixture@example.org")
        ui.runOnIdle {
            kitchen.incomingRecipes.add(IncomingRecipe("other", "Wrong kitchen"))
            kitchen.saveImport("other", Recipe(title = "Wrong kitchen"), null) { error("unexpected save") }
            kitchen.queueShare("New recipe")
        }
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.sharedRecipe?.text == "New recipe" }
        ui.activityRule.scenario.recreate()
        await("fixture@example.org")
        repeat(2) { ui.onNodeWithContentDescription("Back").performClick(); ui.waitForIdle() }
        await("New recipe")
        ui.runOnIdle { kitchen.discardShare("other", kitchen.state.value.sharedRecipe!!.id) }
        ui.waitForIdle()
        assertEquals("New recipe", kitchen.state.value.sharedRecipe?.text)
        tap("Dismiss")
        await("What’s in your kitchen?")
        assertTrue(kitchen.state.value.recipes.isEmpty())
        assertEquals(null, kitchen.state.value.sharedRecipe)
    }

    @Test fun incomingSharePreservesPublicationAndActiveImportReview() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Apple pie")
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        tap("Recipes")
        tap(recipe.title)
        recipeAction("Publish to community")
        await("Share with the community")
        val link = "https://example.org/tea"
        ui.runOnIdle { kitchen.queueShare(link) }
        ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.sharedRecipe?.text == link }
        ui.activityRule.scenario.recreate()
        await("Share with the community")
        tap("Close")
        await(link)
        val edited = "https://example.org/tea?dish=2"
        ui.onNodeWithText("Recipe link").performTextReplacement(edited)
        ui.runOnIdle { kitchen.saveRecipe(Recipe(title = "Tea", sourceURL = link)) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.activityRule.scenario.recreate()
        await(edited)
        tap("Dismiss")
        awaitRecipe()
        ui.onNodeWithText(recipe.title).assertExists()
        assertEquals(null, kitchen.state.value.sharedRecipe)
    }

    @Test fun incomingSharesWaitForEditsAndAreConsumedOnceInOrder() {
        await("What’s in your kitchen?")
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved fruit")
        fun send(text: String) {
            ui.runOnIdle {
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                    ui.activity, android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text))
            }
        }
        send("Toast\nIngredients\n2 slices bread\nSteps\nToast it.")
        send("Kitchen test https://example.org/toast")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        ui.waitUntil(10_000) {
            ui.waitForIdle()
            kitchen.incomingRecipes.isEmpty() && !kitchen.state.value.busy
        }
        assertTrue(kitchen.state.value.sharedRecipe?.text?.startsWith("Toast\n") == true)
        ui.onNodeWithText("Cancel").assertIsEnabled()
        ui.onNodeWithText("Unsaved fruit").assertExists()
        tap("Cancel")
        tap("Review recipe")
        await("2 slices bread")
        tap("Save")
        await("https://example.org/toast")
        ui.activityRule.scenario.recreate()
        await("https://example.org/toast")
        tap("Dismiss")
        await("Toast it.")
        recipeAction("Delete recipe")
        tap("Delete")
        await("Your recipe book")
    }

    @Test fun scanPagesSurviveRecreationAndAreRemovedOnCancel() {
        tap("Recipes")
        ui.onNodeWithContentDescription("Add recipe").performClick()
        tap("Scan a recipe")
        val cache = java.io.File(ui.activity.cacheDir, "recipe-pages")
        val before = cache.list().orEmpty().toSet()
        for (i in 1..2) {
            tap("Use test page")
            await("Page $i")
        }
        assertEquals(2, cache.list().orEmpty().toSet().minus(before).size)
        ui.activityRule.scenario.recreate()
        await("Page 2")
        ui.onNodeWithContentDescription("Move Page 2 earlier").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Remove Page 1").performScrollTo().performClick()
        ui.onNodeWithText("Page 2").assertDoesNotExist()
        tap("Cancel")
        await("Your recipe book")
        assertEquals(before, cache.list().orEmpty().toSet())
    }

    @Test fun recipeDraftSurvivesDeletionAndRecreationWithoutRestoringTheOriginal() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val original = Recipe(title = "Cornbread")
        ui.runOnIdle { kitchen.saveRecipe(original) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        tap("Recipes")
        tap(original.title)
        recipeAction("Edit")
        ui.onNodeWithText("Recipe title").performTextReplacement("Skillet bread")
        KitchenStore(ui.activity.application).use { it.removeRecipe(original.id) }
        tap("Save")
        await("Deleted on another device")
        assertEquals(false, kitchen.state.value.error)
        await("Skillet bread")
        tap("Save a copy")
        await("Save a separate recipe?")
        ui.activityRule.scenario.recreate()
        await("Save a separate recipe?")
        await("Skillet bread (copy)")
        ui.onNodeWithText("Copy title").performTextClearance()
        ui.onNodeWithText("Save copy").assertIsNotEnabled()
        tap("Keep editing")
        await("Deleted on another device")
        tap("Save a copy")
        ui.onNodeWithText("Copy title").performTextReplacement("Skillet cornbread")
        tap("Save copy")
        ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        assertTrue(original.id != kitchen.state.value.recipes.single().id)
        assertEquals("Skillet cornbread", kitchen.state.value.recipes.single().title)
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        tap("Shopping")
    }

    @Test fun writeScaleFavoriteEditAndRemoveRecipe() {
        tap("Recipes")
        await("Your recipe book")
        ui.onNodeWithContentDescription("Add recipe").performClick()
        tap("New recipe")
        ui.onNodeWithText("Recipe title").performTextInput("Sunday bread")
        ui.onNodeWithText("Servings").performTextInput("2")
        ui.onNodeWithText("One ingredient per line").performTextInput("1½ cups flour")
        ui.onNodeWithText("Add ingredient").performScrollTo().performClick()
        ui.onNodeWithText("One step per line").performScrollTo().performTextInput("Fold dough")
        ui.activityRule.scenario.recreate()
        await("New recipe")
        tap("Save")
        await("1½ cups")
        ui.onNode(hasText("flour") and hasText("1½ cups")).assertExists()
        ui.onNodeWithText("Fold dough").assertExists()
        ui.onNodeWithText("+").performScrollTo().performClick()
        await("2¼ cups")
        ui.onNode(hasText("flour") and hasText("2¼ cups")).assertExists()
        ui.onNodeWithContentDescription("Favorite Sunday bread").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("Unfavorite Sunday bread").fetchSemanticsNodes().isNotEmpty() }
        recipeAction("Edit")
        ui.onNodeWithText("Recipe title").performTextReplacement("Saturday bread")
        tap("Save")
        await("Saturday bread")
        ui.onNodeWithContentDescription("Back to recipes").performClick()
        tap("Favorites")
        tap("Saturday bread")
        recipeAction("Delete recipe")
        tap("Delete")
        await("Your recipe book")
    }

    @Test fun reminderBodyAndActionRouteThroughMainActivityAndKeepThePantryFilterOnRotation() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val now = java.time.ZonedDateTime.now()
        val milk = Food(name = "Milk", expires = now.toLocalDate())
        val recipe = Recipe(title = "Steamed milk", ingredients = listOf(Ingredient("Milk", 1.0, "each")))
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(milk) }
        ready()
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        val notice = ExpiryAlerts.notification(ui.activity, "local",
            requireNotNull(expiryNotice(listOf(milk), now.toLocalDate(), 3)), now)
        fun open(token: android.app.PendingIntent) = ui.runOnIdle {
            val intent = org.robolectric.Shadows.shadowOf(token).savedIntent
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .callActivityOnNewIntent(ui.activity, intent)
        }
        open(notice.contentIntent)
        await(recipe.title)
        ui.onNodeWithText("Use it up").assertIsSelected()
        open(notice.actions.single().actionIntent)
        await("Use soon · 1")
        ui.onNodeWithText("Use soon · 1").assertIsSelected()
        ui.activityRule.scenario.recreate()
        await(milk.name)
        ui.onNodeWithText("Use soon · 1").assertIsSelected()
        assertEquals(listOf(milk), kitchen.state.value.items)
    }

    @Test fun openingATimerPreservesAnUnrelatedEditorAndIgnoresStaleAlerts() {
        await("What’s in your kitchen?")
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val recipe = Recipe(title = "Timed rice", steps = listOf(RecipeStep("Boil 10 minutes")))
        val timer = CookTimer("Step 1", 600)
        fun ready() = ui.waitUntil(10_000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.saveRecipe(recipe) }
        ready()
        ui.runOnIdle { kitchen.session(CookSession(recipe.id, 1.0, page = 1, showing = false).add(timer)) }
        ready()
        ui.onNodeWithContentDescription("Add food").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("Unsaved basil")
        fun open(target: TimerTarget) = ui.runOnIdle {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                ui.activity, android.content.Intent(TimerAlerts.OPEN).setData(target.address)
                    .putExtra(TimerAlerts.TIMER_ID, target.id))
        }
        for (stale in listOf(TimerTarget(newId(), null),
            TimerTarget.forTimer("another", recipe.id, timer),
            TimerTarget.forTimer("local", newId(), timer),
            TimerTarget.forTimer("local", recipe.id, timer.copy(started = timer.started - 1)))) {
            open(stale)
            ui.waitForIdle()
            ui.onNodeWithText("Unsaved basil").assertExists()
        }
        open(TimerTarget.forTimer("local", recipe.id, timer))
        await("Step 1 of 1")
        ui.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        await("Unsaved basil")
        tap("Cancel")
        tap("Recipes")
        ui.onNodeWithTag("recipeCard-${recipe.id}").performClick()
        recipeAction("Delete recipe")
        tap("Delete")
        await("Your recipe book")
    }

    @Test fun switchingAccountsHidesTheCacheButOnlyRevocationDiscardsPendingEdits() {
        await("What’s in your kitchen?")
        val app = ui.activity.application
        val firstModels = androidx.lifecycle.ViewModelStore()
        fun newKitchen(models: androidx.lifecycle.ViewModelStore) = ui.runOnIdle {
            androidx.lifecycle.ViewModelProvider(models,
                androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        val kitchen = newKitchen(firstModels)
        val key = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
        val item = Food(name = "Household oats", shopping = true)
        val local = Food(name = "Local milk")
        fun ready() {
            ui.waitUntil(10_000) { ui.waitForIdle(); kitchen.state.value.placement != null && !kitchen.state.value.busy }
        }
        fun connect(error: CloudFailure? = null) {
            val gateway = object : CloudGateway {
                override val key = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
                override fun snapshot(): Map<String, CloudRecord> {
                    if (error != null) throw error
                    return mapOf(item.id to CloudRecords.food(item).copy(tag = "first"))
                }
                override fun commit(operations: List<CloudOperation>) = error("No writes expected")
            }
            val channel = object : HouseholdConnection {
                override fun open() = gateway
                override fun finish(success: Boolean) = Unit
                override fun close() = Unit
            }
            ui.runOnIdle { kitchen.exchange(channel) }
            ready()
        }
        ready()
        ui.runOnIdle { kitchen.save(local) }
        ready()
        val original = kitchen.state.value.items
        org.junit.Assert.assertTrue(local in original)
        connect()
        org.junit.Assert.assertEquals(item.id, kitchen.state.value.items.single().id)
        ui.runOnIdle { kitchen.save(item.copy(checked = true)) }
        ready()
        org.junit.Assert.assertEquals(1, kitchen.state.value.pending)
        connect(CloudFailure("NETWORK_UNAVAILABLE"))
        org.junit.Assert.assertEquals(1, kitchen.state.value.pending)
        org.junit.Assert.assertTrue(kitchen.state.value.items.single().checked)
        connect(CloudFailure("ACCOUNT_CHANGED"))
        org.junit.Assert.assertEquals(original, kitchen.state.value.items)
        ui.runOnIdle { firstModels.clear() }
        KitchenStore(app, key).use { db ->
            org.junit.Assert.assertTrue(db.items().single().checked)
        }
        // Reopen the saved test household with the original account.
        KitchenSelection(app).select(key)
        val models = androidx.lifecycle.ViewModelStore()
        val reopened = newKitchen(models)
        ui.waitUntil(10_000) { ui.waitForIdle(); !reopened.state.value.busy && reopened.state.value.pending == 1 }
        val removed = object : HouseholdConnection {
            override fun open(): CloudGateway = throw SharedZoneRemoved(key)
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        ui.runOnIdle { reopened.exchange(removed) }
        ui.waitUntil(10_000) { ui.waitForIdle(); !reopened.state.value.busy && reopened.state.value.selected == "local" }
        org.junit.Assert.assertFalse(ui.activity.getDatabasePath(key.database).exists())
        org.junit.Assert.assertEquals(original, reopened.state.value.items)
        ui.runOnIdle { models.clear() }
    }

    @Test fun ownerAccessReviewNeverUploadsPendingGroceriesOrSwitchesKitchens() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val account = newId()
        val owner = HouseholdKey(account, account, TEST_ZONE, false, "development")
        val initialPeople = listOf(HouseholdPerson("Sam", true, false, true), HouseholdPerson("Bea", false, true, false))
        var lookups = 0
        var actions = 0
        var result: Boolean? = null
        var interrupted = true
        val link = object : HouseholdConnection {
            override fun open() = object : CloudGateway {
                override val key = owner
                override val people get() = if (actions == 0) initialPeople else initialPeople.take(1)
                override fun snapshot(): Map<String, CloudRecord> {
                    lookups++
                    return emptyMap()
                }
                override fun manage(): String {
                    actions++
                    if (interrupted) throw CloudFailure("OWNER_UNCONFIRMED")
                    return "cancel"
                }
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) { result = success }
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.exchange(link) }
        ready()
        val pending = Food(name = "Offline rice", shopping = true)
        ui.runOnIdle { kitchen.save(pending) }
        ready()
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Manage household").performScrollTo().performClick()
        await("Manage your household?")
        ui.activityRule.scenario.recreate()
        tap("Cancel")
        assertEquals(0, actions)
        ui.runOnIdle { kitchen.exchange(link, managing = owner) }
        ready()
        assertEquals(false, result)
        assertEquals(null, kitchen.state.value.people)
        assertEquals(listOf(pending), kitchen.state.value.items)
        assertEquals(1, kitchen.state.value.pending)
        interrupted = false
        ui.runOnIdle { kitchen.exchange(link, managing = owner) }
        ready()
        await("Invitation cancelled.")
        tap("OK")
        await("Just you")
        assertEquals(true, result)
        assertEquals(owner.database, kitchen.state.value.selected)
        assertEquals(1, kitchen.state.value.pending)
        assertEquals(1, lookups)
        assertEquals(2, actions)
    }

    @Test fun householdPeopleSurviveRotationAndOfflineEditsButClearOnSwitchOrFailedRefresh() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val member = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val personal = member.copy(account = member.owner, shared = false)
        var guest = true
        var fail = false
        val link = object : HouseholdConnection {
            override fun open() = object : CloudGateway {
                override val key = if (guest) member else personal
                override val people = if (guest) listOf(
                    HouseholdPerson("Sam Rivera", true, false, false),
                    HouseholdPerson("Alex", false, false, true),
                    HouseholdPerson("Invited person", false, true, false, named = false)
                ) else listOf(
                    HouseholdPerson("Robin", true, false, true),
                    HouseholdPerson("Bea", false, true, false, "bea@example.org")
                )
                override fun snapshot(): Map<String, CloudRecord> {
                    if (fail) throw CloudFailure("NETWORK_UNAVAILABLE")
                    return emptyMap()
                }
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        fun openPeople(summary: String) {
            ui.onNodeWithContentDescription("Settings").performClick()
            await(summary)
            tap("Household")
            await("People")
        }
        ui.runOnIdle { kitchen.exchange(link) }
        ready()
        openPeople("Sam’s kitchen")
        ui.onNodeWithText("Manage household").assertDoesNotExist()
        await("Sam Rivera")
        await("Owner")
        await("You")
        await("Invited")
        await("Waiting to join")
        ui.activityRule.scenario.recreate()
        await("Sam Rivera")
        ui.runOnIdle { kitchen.save(Food(name = "Offline apples")) }
        ready()
        await("Sam Rivera")
        assertEquals(1, kitchen.state.value.pending)
        fail = true
        ui.runOnIdle { kitchen.exchange(link) }
        ready()
        ui.onNodeWithText("Sam Rivera").assertDoesNotExist()
        assertEquals(null, kitchen.state.value.people)
        assertEquals(1, kitchen.state.value.pending)
        ui.runOnIdle { kitchen.useLocal() }
        ready()
        assertEquals(null, kitchen.state.value.people)
        guest = false
        fail = false
        ui.runOnIdle { kitchen.exchange(link) }
        ready()
        openPeople("Invite waiting")
        await("Owner · You")
        await("Waiting to join · bea@example.org")
        ui.onNodeWithText("Sam Rivera").assertDoesNotExist()
        ui.onNodeWithText("Switch to local kitchen").performScrollTo().performClick()
        ready()
        assertEquals(null, kitchen.state.value.people)
        ui.onNodeWithText("Waiting to join · bea@example.org").assertDoesNotExist()
    }

    @Test fun restoreOfflineOwnerNeedsSameAccountAndSeparateApproval() = restoreSaved("existing")
    @Test fun restoreOfflineOwnerCanStartWithANewPrivateZone() = restoreSaved("new")
    @Test fun restoreOfflineOwnerNeverSendsOutstandingEdits() = restoreSaved("pending")

    private fun restoreSaved(mode: String) {
        val app = ui.activity.application
        val selection = KitchenSelection(app)
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val account = newId()
        val key = HouseholdKey(account, account, TEST_ZONE, false, "development")
        val fresh = key.copy(revision = 1)
        val other = newId()
        val pear = Food(name = "Saved pear")
        val pending = Food(name = "Outbox")
        val existing = Food(name = "Saved tea")
        KitchenStore(app, key).use { it.save(pear) }
        val saved = selection.retain(key)
        if (mode == "pending") KitchenStore(app, fresh).use { it.save(pending) }
        var calls = 0
        var creations = 0
        fun restore(identity: String) = object : HouseholdConnection {
            override val restoring = true
            override val creating = mode == "new"
            override fun open() = object : CloudGateway {
                override val key = key.copy(account = identity, owner = identity)
                override fun createPersonal() { creations++ }
                override fun snapshot(): Map<String, CloudRecord> {
                    calls++
                    return if (creating) emptyMap() else mapOf(existing.id to CloudRecords.food(existing).copy(tag = "v"))
                }
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload during restore")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        fun household() {
            ui.onNodeWithContentDescription("Settings").performClick()
            tap("Household")
        }
        ui.runOnIdle { kitchen.openOffline(saved) }
        ready()
        household()
        await("Open existing kitchen")
        ui.onNodeWithText("Create test kitchen").performScrollTo().performClick()
        await("Create test kitchen?")
        tap("Cancel")
        ui.runOnIdle { kitchen.exchange(restore(other)) }
        ready()
        assertEquals(saved, selection.current())
        assertEquals(0, calls)
        assertEquals(0, creations)
        assertTrue(kitchen.state.value.syncStatus!!.contains("same Apple Account"))
        ui.runOnIdle { kitchen.exchange(restore(account)) }
        ready()
        assertEquals(1, calls)
        assertEquals(if (mode == "new") 1 else 0, creations)
        assertEquals(fresh, selection.current())
        if (mode == "pending") {
            await("Household update")
            tap("OK")
            assertEquals(listOf(pending), kitchen.state.value.items)
            assertEquals(1, kitchen.state.value.pending)
            assertEquals(null, kitchen.transferReview.value)
            household()
            await("Offline kitchens")
            ui.onNodeWithText("Review copy 1", substring = true).assertIsNotEnabled()
            return
        }
        await("Restore missing items?")
        ui.activityRule.scenario.recreate()
        tap("Review items")
        await("Saved pear · 1 each")
        tap("Keep separate")
        assertEquals(0, kitchen.state.value.pending)
        assertEquals(if (mode == "new") emptyList() else listOf(existing), kitchen.state.value.items)
        household()
        await("Offline kitchens")
        ui.onNodeWithText("Review copy 1", substring = true).performScrollTo().performClick()
        tap("Restore items")
        await("Household update")
        tap("OK")
        ready()
        assertEquals(1, kitchen.state.value.pending)
        assertTrue(pear in kitchen.state.value.items)
        assertEquals(1, calls)
        KitchenStore(app, saved).use { assertEquals(listOf(pear), it.items()) }
    }

    @Test fun ownerRemovalKeepsOfflineCopySeparateFromRecreatedKitchen() = ownerRemoval("confirmed")
    @Test fun ownerRemovalLostReplyDoesNotResendOrEraseTheCopy() = ownerRemoval("lost")
    @Test fun ownerRemovalElsewhereKeepsPendingLocalEdits() = ownerRemoval("elsewhere")

    private fun ownerRemoval(scenario: String) {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val account = newId()
        val owner = HouseholdKey(account, account, TEST_ZONE, false, "development")
        val fruit = Food(name = "Offline apples")
        val milk = Food(name = "New kitchen milk")
        val unsent = Food(name = "Offline carrots")
        var remote = fruit
        var removes = 0
        var missing = false
        val selection = KitchenSelection(ui.activity)
        fun session(remove: Boolean = false) = object : HouseholdConnection {
            override val removing = remove
            override fun open() = object : CloudGateway {
                override val key = owner
                override fun snapshot(): Map<String, CloudRecord> {
                    if (missing) throw PersonalZoneRemoved()
                    return mapOf(remote.id to CloudRecords.food(remote).copy(tag = "live"))
                }
                override fun removePersonal() {
                    check(remove)
                    removes++
                    assertTrue(selection.current() is OfflineKitchen)
                    if (scenario == "lost") throw CloudFailure("TIMEOUT")
                }
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        fun household() {
            ui.onNodeWithContentDescription("Settings").performClick()
            tap("Household")
        }
        ui.runOnIdle { kitchen.exchange(session()) }
        ready()
        household()
        val label = "Remove test kitchen from iCloud"
        ui.onNodeWithText(label).performScrollTo().performClick()
        await("$label?")
        tap("Cancel")
        assertEquals(0, removes)
        assertEquals(owner, selection.current())
        if (scenario == "elsewhere") {
            ui.runOnIdle { kitchen.save(unsent) }
            ready()
            ui.onNodeWithText(label).assertIsNotEnabled()
            ui.runOnIdle { kitchen.exchange(session(true)) }
            assertEquals(0, removes)
            missing = true
        }
        ui.runOnIdle { kitchen.exchange(session(!missing)) }
        await("Household update")
        if (scenario == "lost") assertTrue(kitchen.state.value.syncStatus!!.contains("Couldn’t verify removal"))
        tap("OK")
        ready()
        val copy = selection.current() as OfflineKitchen
        assertEquals(owner.database, copy.database)
        assertTrue(kitchen.state.value.offline)
        assertEquals(null, kitchen.currentHousehold)
        assertEquals(0, kitchen.state.value.pending)
        val expected = if (missing) setOf(fruit.id, unsent.id) else setOf(fruit.id)
        assertEquals(expected, kitchen.state.value.items.map { it.id }.toSet())
        ui.onNodeWithText("Sync with iCloud").assertDoesNotExist()
        ui.onNodeWithText("Switch to local kitchen").performScrollTo().performClick()
        ready()
        assertTrue(kitchen.state.value.items.isEmpty())
        assertEquals(null, kitchen.state.value.deletion)
        val temporary = Food(name = "Local only")
        ui.runOnIdle { kitchen.save(temporary) }
        ready()
        ui.runOnIdle { kitchen.delete(temporary) }
        ready()
        val notice = requireNotNull(kitchen.state.value.deletion)
        ui.runOnIdle { kitchen.undoDelete(notice) }
        ready()
        assertEquals(temporary, kitchen.state.value.items.single())
        ui.runOnIdle { kitchen.delete(temporary) }
        ready()
        remote = milk
        missing = false
        ui.runOnIdle { kitchen.exchange(session()) }
        ready()
        assertEquals(owner.copy(revision = 1), selection.current())
        assertEquals(milk, kitchen.state.value.items.single())
        ui.runOnIdle { kitchen.useLocal() }
        ready()
        household()
        await("Offline kitchens")
        ui.onNodeWithText("Open copy 1", substring = true).performScrollTo().performClick()
        ready()
        assertEquals(copy, selection.current())
        assertEquals(expected, kitchen.state.value.items.map { it.id }.toSet())
        assertEquals(if (scenario == "elsewhere") 0 else 1, removes)
    }

    @Test fun ownerSetupKeepsOriginalUntilReviewedAndCannotReplaceAnOfflineCopy() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val own = Food(name = "Local dates")
        val account = newId()
        val key = HouseholdKey(account, account, TEST_ZONE, false, "development")
        var attempts = 0
        val channel = object : HouseholdConnection {
            override val creating = true
            override fun open() = object : CloudGateway {
                override val key = key
                override fun createPersonal() {
                    attempts++
                    if (attempts == 1) throw CloudFailure("TIMEOUT")
                }
                override fun snapshot() = emptyMap<String, CloudRecord>()
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(own) }
        ready()
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Create test kitchen").performScrollTo().performClick()
        await("Create test kitchen?")
        tap("Cancel")
        ui.runOnIdle { kitchen.exchange(channel) }
        ready()
        assertEquals("local", kitchen.state.value.selected)
        assertTrue(kitchen.state.value.syncStatus!!.contains("Setup interrupted"))
        ui.runOnIdle { kitchen.exchange(channel) }
        await("Copy local items to iCloud?")
        tap("Keep separate")
        assertEquals(key.database, kitchen.state.value.selected)
        assertTrue(kitchen.state.value.items.isEmpty())
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Review local kitchen").performScrollTo().performClick()
        tap("Review items")
        await("Local dates · 1 each")
        tap("Copy to iCloud")
        await("Household update")
        tap("OK")
        ready()
        assertEquals(1, kitchen.state.value.pending)
        ui.onNodeWithText("Review local kitchen").assertIsNotEnabled()
        ui.onNodeWithText("Switch to local kitchen").performScrollTo().performClick()
        ready()
        ui.runOnIdle { kitchen.exchange(channel) }
        ready()
        assertEquals(2, attempts)
        assertTrue(kitchen.state.value.syncStatus!!.contains("already has a copy"))
        assertEquals(listOf(own), kitchen.state.value.items)
        KitchenStore(ui.activity, key).use { assertEquals(own.name, it.items().single().name) }
    }

    @Test fun bringLocalReviewCanBeDeclinedReopenedAndConfirmedOffline() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val own = Food(name = "Local pears")
        val oats = Food(name = "Shared oats")
        val channel = object : HouseholdConnection {
            override fun open() = object : CloudGateway {
                override val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
                override fun snapshot() = mapOf(oats.id to CloudRecords.food(oats).copy(tag = "remote"))
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(own) }
        ready()
        ui.runOnIdle { kitchen.exchange(channel) }
        await("Bring my kitchen along?")
        ui.activityRule.scenario.recreate()
        tap("Review items")
        await("Local pears · 1 each")
        tap("Start fresh with theirs")
        assertEquals(0, kitchen.state.value.pending)
        assertEquals(oats.id, kitchen.state.value.items.single().id)
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Bring my kitchen along").performScrollTo().performClick()
        await("Copy local items?")
        tap("Copy to household")
        await("Household update")
        tap("OK")
        ready()
        assertEquals(1, kitchen.state.value.pending)
        assertEquals(setOf(own.name, oats.name), kitchen.state.value.items.map { it.name }.toSet())
        ui.onNodeWithText("Bring my kitchen along").assertIsNotEnabled()
        ui.onNodeWithText("Switch to local kitchen").performScrollTo().performClick()
        ready()
        assertEquals("local", kitchen.state.value.selected)
        assertEquals(listOf(own), kitchen.state.value.items)
    }

    @Test fun leaveMemberConfirmationCancelLostReceiptAndReturnToOriginalKitchen() {
        val app = ui.activity.application
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val own = Food(name = "Local kiwi")
        val oats = Food(name = "Shared oats")
        var success = false
        var attempts = 0
        var finished: Boolean? = null
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = mapOf(oats.id to CloudRecords.food(oats).copy(tag = "remote"))
            override fun commit(operations: List<CloudOperation>) = error("Unexpected write")
            override fun leave() {
                attempts++
                if (!success) throw CloudFailure("LEAVE_UNCONFIRMED")
            }
        }
        val channel = object : HouseholdConnection {
            override fun open() = gateway
            override fun finish(success: Boolean) { finished = success }
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(own) }
        ready()
        ui.runOnIdle { kitchen.exchange(channel) }
        ready()
        tap("Start fresh with theirs")
        await(oats.name)
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Leave household").performScrollTo().performClick()
        await("Leave this household?")
        ui.activityRule.scenario.recreate()
        await("Leave this household?")
        tap("Cancel")
        assertEquals(0, attempts)
        val localRow = Food(name = "Pending", shopping = true)
        ui.runOnIdle { kitchen.save(localRow) }
        ready()
        ui.onNodeWithText("Leave household").assertIsNotEnabled()
        ui.runOnIdle { kitchen.exchange(channel, leaving = key) }
        ready()
        assertEquals(0, attempts)
        ui.runOnIdle { kitchen.delete(localRow) }
        ready()
        ui.onNodeWithText("Leave household").assertIsEnabled()
        ui.runOnIdle { kitchen.exchange(channel, leaving = key) }
        ready()
        assertEquals(false, finished)
        assertEquals(1, attempts)
        assertEquals(oats.id, kitchen.state.value.items.single().id)
        assertEquals(key, KitchenSelection(app).current())
        success = true
        ui.runOnIdle { kitchen.exchange(channel, leaving = key) }
        ready()
        await("Household update")
        tap("OK")
        await(own.name)
        assertEquals(true, finished)
        assertEquals(2, attempts)
        assertEquals(null, KitchenSelection(app).current())
        org.junit.Assert.assertFalse(app.getDatabasePath(key.database).exists())
        assertEquals(listOf(own), kitchen.state.value.items)
    }

    @Test fun personalPreviewNeedsExplicitConfirmationAndSurvivesRotationWithoutChangingKitchens() {
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val member = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val personal = member.personalKey()
        val sharedFood = Food(name = "Shared oats")
        val privateFood = Food(name = "Personal pears")
        val finishes = mutableListOf<Boolean>()
        fun channel(source: HouseholdKey, fail: Boolean = false) = object : HouseholdConnection {
            override fun open() = object : CloudGateway {
                override val key = source
                override fun snapshot(): Map<String, CloudRecord> {
                    if (fail) throw CloudFailure("CANCELLED")
                    val row = if (source.shared) sharedFood else privateFood
                    return mapOf(row.id to CloudRecords.food(row).copy(tag = "server"))
                }
                override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            }
            override fun finish(success: Boolean) { finishes.add(success) }
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        fun preview(fail: Boolean = false) {
            ui.runOnIdle { kitchen.exchange(channel(personal, fail), previewing = member) }
            ready()
            assertEquals(member, kitchen.currentHousehold)
            assertEquals(listOf(sharedFood.id), kitchen.state.value.items.map { it.id })
            assertEquals(0, kitchen.state.value.pending)
        }
        ui.runOnIdle { kitchen.exchange(channel(member)) }
        ready()
        ui.onNodeWithContentDescription("Settings").performClick()
        tap("Household")
        ui.onNodeWithText("Preview my iCloud kitchen").performScrollTo().assertIsEnabled()
        preview(fail = true)
        await("Personal kitchen preview cancelled.")
        assertEquals(null, kitchen.transferReview.value)
        preview()
        await("Copy personal iCloud items?")
        ui.activityRule.scenario.recreate()
        tap("Review items")
        await("Personal pears · 1 each")
        tap("Cancel")
        assertEquals(null, kitchen.transferReview.value)
        preview()
        tap("Copy to household")
        await("Household update")
        tap("OK")
        ready()
        assertEquals(1, kitchen.state.value.pending)
        assertEquals(setOf(sharedFood.name, privateFood.name), kitchen.state.value.items.map { it.name }.toSet())
        ui.onNodeWithText("Preview my iCloud kitchen").assertIsNotEnabled()
        assertEquals(listOf(true, false, true, true), finishes)
        assertEquals(false, ui.activity.getDatabasePath(personal.database).exists())
    }

    @Test fun exitReopensPersonalAfterReceiptOrRemovalAndKeepsPhoneDataSeparate() {
        personalExit("left")
    }

    @Test fun exitAfterVerifiedRemovalReturnsToPersonalAndKeepsUnsentChanges() {
        personalExit("removed")
    }

    @Test fun exitWithMissingPersonalKitchenKeepsDepartureAndOpensDeviceKitchen() {
        personalExit("missing")
    }

    @Test fun exitWithChangedAccountDoesNotOpenAnyPrivateCache() {
        personalExit("different")
    }

    private fun personalExit(scenario: String) {
        val app = ui.activity.application
        val kitchen = ui.runOnIdle { androidx.lifecycle.ViewModelProvider(ui.activity)[Kitchen::class.java] }
        val member = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val mine = member.personalKey()
        val local = Food(name = "Local pears")
        val shared = Food(name = "Other kitchen pears")
        val personal = Food(name = "Personal pears", shopping = true)
        val unsent = personal.copy(name = "Offline pears")
        if (scenario == "removed") KitchenStore(app, mine).use { it.save(unsent) }
        var departing = false
        var confirmed = false
        var attempts = 0
        var finished: Boolean? = null
        val channel = object : HouseholdConnection {
            override fun open() = object : CloudGateway {
                override val key = member
                override fun snapshot(): Map<String, CloudRecord> {
                    if (departing) {
                        confirmed = true
                        throw SharedZoneRemoved(member)
                    }
                    return mapOf(shared.id to CloudRecords.food(shared).copy(tag = "shared"))
                }
                override fun leave() { confirmed = true }
                override fun commit(operations: List<CloudOperation>) = error("Unexpected household upload")
            }
            override fun openPersonalAfterExit(): CloudGateway {
                check(confirmed && !app.getDatabasePath(member.database).exists())
                check(KitchenSelection(app).current() == null)
                attempts++
                return object : CloudGateway {
                    override val key = if (scenario == "different") HouseholdKey("other", "other", TEST_ZONE,
                        false, "development") else mine
                    override fun snapshot(): Map<String, CloudRecord> {
                        check(scenario != "different")
                        if (scenario == "missing") throw CloudFailure("ZONE_NOT_FOUND")
                        return mapOf(personal.id to CloudRecords.food(personal).copy(tag = "personal"))
                    }
                    override fun commit(operations: List<CloudOperation>) = error("Unexpected personal upload")
                }
            }
            override fun finish(success: Boolean) { finished = success }
            override fun close() = Unit
        }
        fun ready() = ui.waitUntil(10000) { ui.waitForIdle(); !kitchen.state.value.busy }
        ui.runOnIdle { kitchen.save(local) }
        ready()
        ui.runOnIdle { kitchen.exchange(channel) }
        ready()
        tap("Start fresh with theirs")
        assertEquals(0, attempts)
        departing = true
        ui.runOnIdle { kitchen.exchange(channel, leaving = member.takeUnless { scenario == "removed" }) }
        ready()
        await("Household update")
        val restored = scenario in listOf("left", "removed")
        assertEquals(1, attempts)
        assertEquals(restored, finished)
        assertEquals(false, app.getDatabasePath(member.database).exists())
        assertEquals(if (restored) mine else null, KitchenSelection(app).current())
        assertEquals(if (scenario == "removed") 1 else 0, kitchen.state.value.pending)
        val expected = when (scenario) {
            "removed" -> unsent.name
            "left" -> personal.name
            else -> local.name
        }
        assertEquals(listOf(expected), kitchen.state.value.items.map { it.name })
        val notice = requireNotNull(kitchen.state.value.householdNotice)
        org.junit.Assert.assertTrue(notice.startsWith(if (scenario == "removed") "Shared kitchen access ended." else "You left the household."))
        tap("OK")
        ui.activityRule.scenario.recreate()
        ready()
        if (restored) {
            tap("Shopping")
            await(expected)
            ui.runOnIdle { kitchen.useLocal() }
            ready()
        }
        assertEquals(listOf(local), kitchen.state.value.items)
        assertEquals(null, KitchenSelection(app).current())
    }
}
