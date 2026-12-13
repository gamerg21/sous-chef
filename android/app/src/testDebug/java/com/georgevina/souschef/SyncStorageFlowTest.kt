package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class SyncStorageFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private val home = ServerHome("one", "Kitchen A", "owner", true)
    private val second = ServerHome("two", "Kitchen B", "member", false)
    @Volatile private var offline = false
    private var reads = 0
    private val api = object : ServerWriter {
        override val session = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "A".repeat(43))
        override fun homes(): List<ServerHome> {
            if (offline) throw java.io.IOException("Offline")
            return listOf(home, second)
        }
        override fun upload(bytes: ByteArray): String = error("Unexpected upload")
        override fun photo(path: String): ByteArray = error("Unexpected photo")
        override fun absent(home: ServerHome, records: JSONArray) = error("Unexpected check")
        override fun commit(batch: JSONObject): JSONObject = error("Unexpected sync")
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            reads++
            val key = when (operation) {
                "recipes:list" -> "recipes"
                "inventory:list", "shoppingList:get" -> "items"
                "mealPlan:list" -> "entries"
                "expiry:list" -> "outcomes"
                else -> error(operation)
            }
            return JSONObject().put(key, JSONArray())
        }
    }

    private fun launch(cloud: Boolean = false, kitchenScreen: Boolean = false, review: Boolean = false,
                       purchase: Boolean = false, settingsPage: String? = null, recipeReview: Boolean = false,
                       display: (KitchenState) -> KitchenState = { it }): Kitchen {
        val app = ui.activity.application
        val active = if (cloud) HouseholdKey(newId(), newId(), TEST_ZONE, true, "development") else api.session.key(home)
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        if (!cloud) vault.save(api.session)
        KitchenStore(app, active).use { db ->
            if (recipeReview && !cloud) {
                var instruction = "Rest"
                val owner = object : ServerWriter by api {
                    override fun rows(home: ServerHome, operation: String, month: String?) =
                        if (operation != "recipes:list") api.rows(home, operation, month)
                        else JSONObject().put("recipes", JSONArray().put(JSONObject().put("id", "bread")
                            .put("title", "Bread").put("ingredients", JSONArray())
                            .put("steps", JSONArray().put(JSONObject().put("id", "step").put("text", instruction)))))
                }
                val mirror = ServerMirror(owner, home)
                mirror.refresh(db, Placement(app.assets))
                val dish = db.recipes().single()
                db.saveRecipeEdit(dish, dish.copy(steps = listOf(RecipeStep("Rest 10 minutes"))))
                instruction = "Rest 15 minutes"
                mirror.refresh(db, Placement(app.assets))
            } else if (recipeReview) {
                val line = Ingredient("Bread flour", 300.0, "g", mappingLabel = "Flour")
                val dish = Recipe(title = "Bread", ingredients = listOf(line))
                var current = CloudRecords.recipe(dish).copy(tag = newId())
                val source = object : CloudGateway {
                    override val key = active as HouseholdKey
                    override fun snapshot() = mapOf(current.id to current)
                    override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> = error("Unexpected send")
                }
                val sync = CloudSync(db, Placement(app.assets))
                sync.sync(source)
                db.saveRecipeEdit(dish, dish.copy(ingredients = emptyList()))
                current = CloudRecords.recipe(dish.copy(ingredients = listOf(line.copy(quantity = 500.0)))).copy(tag = newId())
                assertThrows(RecipeConflict::class.java) { sync.sync(source) }
            } else if (purchase) {
                var note = "Green"
                val owner = object : ServerWriter by api {
                    override fun rows(home: ServerHome, operation: String, month: String?) =
                        if (operation != "shoppingList:get") api.rows(home, operation, month)
                        else JSONObject().put("items", JSONArray().put(JSONObject().put("id", "tea")
                            .put("name", "Tea").put("checked", true).put("note", note)))
                }
                val mirror = ServerMirror(owner, home)
                val rules = Placement(app.assets)
                mirror.refresh(db, rules)
                db.putAway()
                note = "Decaf"
                mirror.refresh(db, rules)
            } else if (review) {
                var changed = false
                val owner = object : ServerWriter by api {
                    override fun rows(home: ServerHome, operation: String, month: String?) =
                        if (operation != "inventory:list") api.rows(home, operation, month)
                        else JSONObject().put("items", JSONArray().put(JSONObject()
                            .put("id", "oats").put("name", "Oats").put("locationId", "pantry")
                            .put("unit", if (changed) "kg" else "g").put("quantity", if (changed) 0.5 else 500)))
                }
                val mirror = ServerMirror(owner, home)
                val rules = Placement(app.assets)
                mirror.refresh(db, rules)
                db.save(db.items().single().copy(quantity = 400.toBigDecimal(), note = "Keep me"))
                changed = true
                mirror.refresh(db, rules)
            } else if (!cloud) ServerMirror(api, home).refresh(db, Placement(app.assets))
            db.save(Food(name = "Beans"))
            db.saveRecipe(Recipe(title = "Soup"))
        }
        KitchenSelection(app).select(active)
        val kitchen = ui.runOnIdle {
            ViewModelProvider(ui.activity, object : ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    modelClass.cast(Kitchen(app, CompanionServer(app, vault) { api }))!!
            })[Kitchen::class.java]
        }
        ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.state.value.placement != null && !kitchen.state.value.busy }
        if (!cloud) {
            ui.runOnIdle { kitchen.server(ServerCommand.Restore) }
            ui.waitUntil(8_000) { ui.waitForIdle(); kitchen.serverStatus.value.loaded }
        }
        if (kitchenScreen) ui.runOnIdle { kitchen.setup.complete() }
        reads = 0
        offline = true
        ui.setContent {
            val state by kitchen.state.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme(colorScheme = kitchenColors()) {
                    androidx.compose.material3.Surface {
                        if (settingsPage != null) {
                            KitchenSettings(kitchen, display(state), remember { PantrySettings(app) }, settingsPage) {}
                        } else if (kitchenScreen) SousChef(kitchen)
                        else Box(Modifier.padding(horizontal = 20.dp)) { SyncStorage(kitchen, display(state)) {} }
                    }
                }
            }
        }
        return kitchen
    }

    private fun visible(label: String): SemanticsNodeInteraction {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()
    }

    @Test fun doubleTextRecipeReviewShowsRemovalAndPantryLinkAndRestoresOnlyTheList() {
        val kitchen = launch(cloud = true, recipeReview = true)
        visible("Review recipe changes")
        visible("No ingredients")
        visible("500 g Bread flour · Pantry match · Flour")
        visible("Keep both recipes").assertIsEnabled()
        visible("Use household changes").performClick()
        ui.onNodeWithText("Confirm choice").assertIsDisplayed().performClick()
        visible("Recipe saved on this device. Sync again to update the kitchen.")
        assertFalse(kitchen.state.value.recipePending)
        val restored = kitchen.state.value.recipes.single { it.title == "Bread" }.ingredients.single()
        assertEquals("Flour", restored.mappingLabel)
        assertEquals(500.0, requireNotNull(restored.quantity), 0.0)
    }

    @Test fun serverRecipeDecisionAtDoubleTextSizeKeepsRefreshAndDisablesUpload() {
        val kitchen = launch(recipeReview = true)
        visible("Review recipe changes")
        visible("1. Rest 10 minutes")
        visible("1. Rest 15 minutes")
        visible("Sync now").assertIsNotEnabled()
        visible("Refresh from server").assertIsEnabled()
        visible("Keep both recipes").performClick()
        ui.onNodeWithText("Cancel").performClick()
        assertTrue(kitchen.state.value.recipePending)
        visible("Use household changes").performClick()
        ui.onNodeWithText("Confirm choice").performClick()
        visible("Recipe saved on this device. Sync again to update the kitchen.")
        assertFalse(kitchen.state.value.recipePending)
        visible("Sync now").assertIsEnabled()
        assertEquals("Rest 15 minutes", kitchen.state.value.recipes.single { it.title == "Bread" }.steps.single().text)
        assertEquals(0, reads)
    }

    private fun fullTitle(label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse("Title clipped: $label", layouts.single().hasVisualOverflow)
    }

    @Test
    @Config(qualifiers = "w320dp-h360dp-mdpi")
    fun communityServerSummaryAndDirectControlsShareOneScrollablePage() {
        launch(settingsPage = "Community")
        fullTitle("Community")
        visible("Save address").assertIsNotEnabled()
        visible("Blocked cooks and hidden recipes").performClick()
        fullTitle("Blocked and hidden")
        ui.onNodeWithText("No blocked cooks").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Blocked cooks and hidden recipes").assertIsDisplayed()
        visible("Server filters").performClick()
        fullTitle("Server filters")
        ui.onNodeWithContentDescription("Back").performClick()
        visible("Save address").assertIsNotEnabled()
        assertEquals(0, reads)
    }

    @Test
    @Config(qualifiers = "w320dp-h360dp-mdpi")
    fun intelligenceTitleAndConnectionRouteSurviveDoubleText() {
        launch(settingsPage = "Intelligence and Lookups", cloud = true)
        fullTitle("Intelligence and Lookups")
        visible("Companion server").performClick()
        fullTitle("Companion server")
        visible("Return to your local kitchen before connecting a companion server. Your iCloud household stays separate.")
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        fullTitle("Intelligence and Lookups")
        ui.onNodeWithText("Companion server").assertIsDisplayed()
        visible("Open Food Facts lookups")
        assertEquals(0, reads)
    }

    @Test fun serverKitchenHouseholdRouteKeepsItsExplanationAndReturnPath() {
        launch(settingsPage = "Household")
        visible("Companion server").performClick()
        fullTitle("Companion server")
        ui.onNodeWithContentDescription("Back").performClick()
        fullTitle("Household")
        visible("Disconnect the companion server before opening an iCloud household.")
        assertEquals(0, reads)
    }

    @Test fun returningFromFilesUsesLiveReadinessEvenBeforeTheNextFrame() {
        var staleBusy by mutableStateOf(false)
        val kitchen = launch { if (staleBusy) it.copy(busy = true) else it }
        val shadow = org.robolectric.Shadows.shadowOf(ui.activity)
        fun pick(lagging: Boolean): java.io.ByteArrayOutputStream {
            visible("Export recipes").assertIsEnabled().performClick()
            // The writer can finish before the activity launcher runs.
            ui.waitUntil(10_000) {
                ui.waitForIdle()
                !kitchen.state.value.busy && shadow.peekNextStartedActivityForResult() != null
            }
            // Model a delayed collection of the last preparation frame.
            ui.runOnIdle { staleBusy = lagging }
            ui.waitForIdle()
            val bytes = java.io.ByteArrayOutputStream()
            ui.runOnIdle {
                val request = shadow.nextStartedActivityForResult.intent
                val uri = android.net.Uri.parse("content://fixture/returned.json")
                org.robolectric.Shadows.shadowOf(ui.activity.contentResolver).registerOutputStream(uri, bytes)
                if (!lagging) kitchen.serverStatus.value = kitchen.serverStatus.value.copy(syncing = true)
                shadow.receiveResult(request, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
            }
            return bytes
        }
        val data = pick(lagging = true)
        visible("Exported 1 recipe.")
        assertEquals("Soup", JSONObject(data.toString("UTF-8")).getJSONArray("recipes").getJSONObject(0).getString("title"))
        ui.runOnIdle { staleBusy = false }
        val blocked = pick(lagging = false)
        visible("Wait for the kitchen to finish updating and try again.")
        assertEquals(0, blocked.size())
        assertEquals(0, reads)
    }

    @Test fun reviewServerPurchaseAtDoubleTextSizeKeepsBothVersionsOffline() {
        val kitchen = launch(purchase = true)
        visible("Uploads are paused until you review the purchases below.")
        visible("Sync now").assertIsNotEnabled()
        visible("Refresh from server").assertIsEnabled()
        visible("Green")
        visible("Decaf")
        visible("Remove as purchased").performClick()
        ui.onNodeWithText("Cancel").performClick()
        assertTrue(kitchen.state.value.checkoutPending)
        visible("Keep on shopping list").performClick()
        ui.onNodeWithText("Keep grocery").performClick()
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.checkoutPending && !kitchen.state.value.busy }
        visible("Sync now").assertIsEnabled()
        val tea = kitchen.state.value.items.filter { it.name == "Tea" }
        assertEquals("Green", tea.single { !it.shopping }.note)
        assertEquals("Decaf", tea.single { it.shopping }.note)
        assertEquals(0, reads)
    }

    @Test fun reviewHouseholdAmountAtDoubleTextSizePreservesPhoneNoteOffline() {
        val kitchen = launch(review = true)
        visible("Uploads are paused until you review the amounts below.")
        visible("Sync now").assertIsNotEnabled()
        visible("This device · 400 g")
        visible("Household · 0.5 kg")
        visible("Use household amount").performClick()
        ui.onNodeWithText("Cancel").performClick()
        assertTrue(kitchen.state.value.amountPending)
        visible("Use household amount").performClick()
        ui.onNodeWithText("Confirm amount").performClick()
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.amountPending && !kitchen.state.value.busy }
        visible("Sync now").assertIsEnabled()
        val oats = kitchen.state.value.items.single { it.name == "Oats" }
        assertEquals("0.5 kg", oats.amount)
        assertEquals("Keep me", oats.note)
        assertEquals(0, reads)
    }

    @Test fun localHttpReviewAtDoubleTextSizeBindsOnlyTheSelectedServer() {
        val commands = mutableListOf<ServerCommand>()
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    ServerSettings(KitchenState(), ServerStatus(loaded = true)) { commands.add(it) }
                }
            }
        }
        val fields = ui.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("http://nas.lan:3000/recipes")
        fields[1].performTextReplacement("fixture@example.org")
        fields[2].performTextReplacement("temporary")
        visible("Sign in to server").performClick()
        ui.onNodeWithText("http://nas.lan:3000/recipes/").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        assertTrue(commands.isEmpty())
        fields[0].performTextReplacement("http://nas.lan:8080/recipes")
        visible("Sign in to server").performClick()
        ui.onNodeWithText("http://nas.lan:8080/recipes/").assertIsDisplayed()
        assertTrue(commands.isEmpty())
        ui.onNodeWithText("Use local HTTP").assertIsDisplayed().performClick()
        val signIn = commands.single() as ServerCommand.Connect
        assertEquals("http://nas.lan:8080/recipes/", signIn.confirmedHttp)
        visible("Sign in to server").assertIsNotEnabled()
    }

    @Test fun storedServerGetsKitchenChoicesWithoutExchangingData() {
        val kitchen = launch()
        visible("2 pending changes")
        visible("2 new")
        visible("Sync now").performClick()
        ui.onNodeWithText("Send changes").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        offline = false
        visible("Retry kitchen list").performClick()
        visible("Kitchen B · member").assertIsEnabled()
        visible("Sync automatically").performClick()
        ui.onNodeWithText("Cancel").performClick()
        assertFalse(kitchen.serverStatus.value.automatic)
        assertEquals(0, reads)
        assertEquals(api.session.key(home).database, kitchen.state.value.selected)
        visible("Export recipes").assertIsEnabled()
    }

    @Test fun householdShowsPendingChangesWithoutServerControls() {
        launch(cloud = true)
        visible("2 pending changes")
        visible("2 new")
        ui.onNodeWithText("Sync automatically").assertDoesNotExist()
        ui.onNodeWithText("Companion server").assertDoesNotExist()
        ui.onNodeWithText("Refresh from server").assertDoesNotExist()
        visible("Household")
        visible("Recipe backup")
    }

    @Test fun compactHeaderAndSyncActionsRemainReachableAtDoubleTextSize() {
        val kitchen = launch(cloud = true, kitchenScreen = true)
        ui.onNodeWithContentDescription("Household sync").assertIsDisplayed().performClick()
        visible("2 pending changes")
        visible("Sync with iCloud").assertIsEnabled()
        ui.onNodeWithText("Close").assertIsDisplayed().performClick()
        assertEquals(2, kitchen.state.value.pending)
        assertFalse(kitchen.state.value.busy)
        ui.onNodeWithContentDescription("Settings").assertIsDisplayed()
    }

    @Test fun delayedReaderCannotReopenARevokedCache() {
        val kitchen = launch(cloud = true)
        visible("2 pending changes")
        val app = ui.activity.application
        val scope = kitchen.state.value.selected
        val key = requireNotNull(kitchen.currentHousehold)
        val revoked = object : HouseholdConnection {
            override fun open(): CloudGateway = throw SharedZoneRemoved(key)
            override fun finish(success: Boolean) = Unit
            override fun close() = Unit
        }
        ui.runOnIdle { kitchen.exchange(revoked) }
        ui.waitUntil(8_000) { ui.waitForIdle(); !kitchen.state.value.busy && kitchen.state.value.selected == "local" }
        assertFalse(app.getDatabasePath(scope).exists())
        assertNull(kotlinx.coroutines.runBlocking { kitchen.syncOverview(scope) })
        assertFalse(app.getDatabasePath(scope).exists())
        ui.onNodeWithText("2 pending changes").assertDoesNotExist()
    }

    @Test fun uncertainReplyTakesPrecedenceOverAnEmptyQueue() {
        ui.setContent {
            MaterialTheme { SyncChangesText(SyncOverview(0, 0, 0, true), server = false) }
        }
        ui.onNodeWithText("No pending changes on this device").assertDoesNotExist()
        ui.onNodeWithText("iCloud may have received the last update.", substring = true).assertIsDisplayed()
    }
}
