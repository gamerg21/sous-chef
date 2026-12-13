package com.georgevina.souschef

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceModelTest {
    private var screen: TextView? = null

    // AICore can deny requests without a visible activity. Keep the sample
    // isolated from MainActivity, the selected kitchen and its preferences.
    private fun foreground(title: String, run: () -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                screen = TextView(activity).apply {
                    textSize = 20f
                    gravity = Gravity.CENTER
                    setPadding(40, 80, 40, 80)
                    text = "Sous Chef\n$title\n\nUsing sample data only"
                    activity.setContentView(this)
                }
            }
            try {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                run()
            } finally { screen = null }
        }
    }

    private fun report(message: String) {
        screen?.let { label -> label.post { label.text = "Sous Chef\n$message\n\nUsing sample data only" } }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("stream", "$message\n")
        })
    }

    @Test fun sortReviewProtectsCheckedItemsAndOfflineEdits() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val milk = Food(name = "Milk", shopping = true, note = "Keep this", createdAt = 1)
        val rice = Food(name = "Rice", shopping = true, createdAt = 2)
        val checked = Food(name = "Eggs", shopping = true, checked = true)
        val stock = Food(name = "Bread")
        val rules = Placement(app.assets)
        val initial = listOf(milk, rice, checked, stock)
        try {
            KitchenStore(app, key).use { db ->
                initial.forEach(db::save)
                val list = ShoppingList(db.items())
                val review = runBlocking { reviewAisles(key.database, list.open, null) }
                assertEquals(listOf("Dairy", "Grains & Rice"), review.changes.map { it.aisle })
                assertEquals(initial.toSet(), db.items().toSet())
                db.save(rice.copy(checked = true))
                assertThrows(android.database.SQLException::class.java) { db.applyAisles(review, rules) }
                assertTrue(db.items().all { it.category.isEmpty() })
                db.save(rice)
                db.applyAisles(review, rules)
            }
            KitchenStore(app, key).use { db ->
                assertEquals(setOf(milk.copy(category = "Dairy"), rice.copy(category = "Grains & Rice"), checked, stock),
                    db.items().toSet())
                assertEquals(4, CloudSync(db, rules).pending())
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun liveModelSortAndStorage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveModel") == "true")
        foreground("Checking grocery suggestions") {
            val status = runBlocking { GeminiNano.status() }
            report("Model before live test: $status")
            assumeTrue(status == ModelStatus.Available)
            val open = listOf("Carrots", "Cheddar cheese", "Ice cream", "Spaghetti").map { Food(name = it, shopping = true) }
            val review = runBlocking { reviewAisles("fixture", open, GeminiNano) }
            assertTrue(review.notice, review.usedModel)
            val choices = review.changes.map { it.aisle }
            report("Suggested fixture aisles: $choices")
            assertEquals(listOf("Produce", "Dairy", "Frozen", "Pasta & Noodles"), choices)
            val storage = runBlocking { GeminiNano.storage("Fresh milk") }
            report("Suggested fixture storage: $storage")
            assertEquals(Place.Fridge, storage)
        }
    }

    @Test fun liveTextReading() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveReading") == "true")
        foreground("Reading a sample recipe and label") {
            val status = runBlocking { GeminiNano.status() }
            report("Model before text extraction: $status")
            assumeTrue(status == ModelStatus.Available)
            val recipe = runBlocking {
                RecipeImporter.paste("Berry salad\nIngredients\n1 cup berries\n2 apples\nMethod\nChop apples.\nMix fruit.")
                    .withDeviceReading(GeminiNano)
            }
            val reading = runBlocking {
                readPackage("HILL FARM\nGreek yogurt\nNet weight 400 g\nKeep refrigerated\nServing size 200 g\nProtein 18 g", GeminiNano)
            }
            assertTrue("Recipe extraction", recipe.assisted)
            assertEquals("Berry salad", recipe.draft.title)
            assertEquals(listOf(1.0, 2.0), recipe.draft.ingredients.map { it.quantity })
            assertEquals(listOf("Chop apples.", "Mix fruit."), recipe.draft.steps.map { it.text })
            assertTrue("Package extraction", reading.assisted)
            assertEquals("Greek yogurt", reading.name)
            assertEquals("Hill Farm", reading.brand)
            assertEquals(PackageChoice(400.0, "g"), reading.amount)
            assertEquals(Place.Fridge, reading.place)
            assertEquals(9.0, reading.nutrition[Nutrient.Protein])
            report("Live recipe and label extraction validated")
        }
    }

    @Test fun liveRecipeChat() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveChat") == "true")
        foreground("Asking about toast") {
            val status = runBlocking { GeminiNano.status() }
            report("Model before recipe chat: $status")
            assumeTrue(status == ModelStatus.Available)
            val recipe = Recipe(title = "Toast", servings = 2, ingredients = listOf(Ingredient("bread", 6.0, "slices")),
                steps = listOf(RecipeStep("Toast the bread.")))
            val question = "How many slices for four people?"
            runBlocking {
                val first = GeminiNano.askRecipe(recipe, emptyList(), question) {}
                assertTrue(Regex("""(?i)\b(twelve|12)\b""").containsMatchIn(first))
                val second = GeminiNano.askRecipe(recipe, listOf(RecipeTurn(question, first)), "And for six people?") {}
                assertTrue(Regex("""(?i)\b(eighteen|18)\b""").containsMatchIn(second))
            }
            report("Live recipe chat completed both turns")
        }
    }

    @Test fun liveRecipeDraft() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRecipe") == "true")
        foreground("Drafting a sample recipe") {
            val status = runBlocking { GeminiNano.status() }
            report("Model before recipe generation: $status")
            assumeTrue(status == ModelStatus.Available)
            val previews = java.util.concurrent.CopyOnWriteArrayList<IdeaProgress>()
            val draft = runBlocking {
                GeminiNano.draftIdea(listOf(Food(name = "Rice"), Food(name = "Carrots")),
                    "A quick vegetarian dinner for two", emptyList()) { previews.add(it) }
            }
            assertTrue(previews.any { it.title.isNotBlank() })
            assertTrue(draft.ingredients.isNotEmpty() && draft.steps.isNotEmpty())
            assertEquals(draft, RecipeCodec.decode(RecipeCodec.encode(draft)))
            report("Live recipe validated with ${draft.ingredients.size} ingredients and ${draft.steps.size} steps")
        }
    }

    @Test fun modelAvailability() {
        if (InstrumentationRegistry.getArguments().getString("prepareModel") == "true")
            foreground("Preparing Gemini Nano") { checkModel(prepare = true) }
        else checkModel(prepare = false)
    }

    private fun checkModel(prepare: Boolean) {
        val status = runBlocking { GeminiNano.status() }
        report("On-device model status: $status")
        check(status != ModelStatus.Retry)
        if (status != ModelStatus.Downloadable && status != ModelStatus.Downloading) return
        if (!prepare) return
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val network = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
        val caps = requireNotNull(network.getNetworkCapabilities(network.activeNetwork))
        check(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) { "Requires unmetered Wi-Fi" }
        check(Environment.getDataDirectory().usableSpace > 8L * 1024 * 1024 * 1024) { "Insufficient storage" }
        var last = -1L
        val ready = runBlocking {
            kotlinx.coroutines.withTimeout(480_000) {
                GeminiNano.download { bytes ->
                    val chunk = bytes / 100_000_000
                    if (chunk != last) {
                        report("Model preparation: ${bytes / 1_000_000} MB")
                        last = chunk
                    }
                }
            }
        }
        report("On-device model status after preparation: $ready")
        check(ready == ModelStatus.Available)
    }
}
