package com.georgevina.souschef

import android.content.ContentValues
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Opt in on an unlocked device. Select the newly created fixture by its
// exact name in DocumentsUI. Do not enumerate, capture or log other files.
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class RecipePickerDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun screen(
        app: FixtureApplication, context: android.content.Context = ui.activity,
        test: (Kitchen, (String) -> Unit) -> Unit
    ) {
        KitchenSelection(app).select(app.source)
        val models = ViewModelStore()
        val kitchen = ui.runOnIdle { app.open(models) }
        var visible by mutableStateOf(true)
        fun await(label: String) = ui.waitUntil(12_000) {
            ui.waitForIdle()
            val state = kitchen.state.value
            check(!state.error)
            state.selected == app.source.database && !state.busy && state.placement != null &&
                ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            ui.setContent {
                val state by kitchen.state.collectAsState()
                CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides context) {
                    if (visible) MaterialTheme { SyncStorage(kitchen, state) { error("Unexpected navigation") } }
                }
            }
            test(kitchen, ::await)
        } finally {
            ui.runOnIdle { visible = false }
            ui.runOnIdle { models.clear() }
        }
    }

    @Test fun openShareSheetAndReturnWithoutSending() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("backupChooser") == "true")
        val host = ui.activity
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        var shared: android.net.Uri? = null
        val context = object : android.content.ContextWrapper(host) {
            override fun startActivity(intent: android.content.Intent) {
                check(intent.action == android.content.Intent.ACTION_CHOOSER)
                @Suppress("DEPRECATION")
                val send = checkNotNull(intent.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT))
                check(send.action == android.content.Intent.ACTION_SEND && send.type == "application/json")
                shared = send.clipData!!.getItemAt(0).uri
                super.startActivity(intent)
            }
        }
        FixtureApplication(host.application, key).use { app ->
            KitchenStore(app, key).use { it.saveRecipe(Recipe(title = "Fixture apple pie")) }
            try {
                screen(app, context) { kitchen, await ->
                    await("Share backup")
                    ui.onNodeWithText("Share backup").performScrollTo().performClick()
                    await("Share recipe backup?")
                    ui.onNodeWithText("Choose app").performClick()
                    ui.waitUntil(10_000) { !host.hasWindowFocus() && shared != null }
                    InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
                        putString("stream", "\nDismiss the Android share sheet without choosing a recipient.\n")
                    })
                    ui.waitUntil(60_000) { host.hasWindowFocus() }
                    await("Prepared 1 recipe for sharing.")
                    assertEquals(1, kitchen.state.value.pending)
                    val data = host.contentResolver.openInputStream(checkNotNull(shared))!!.bufferedReader().use { it.readText() }
                    assertTrue(data.contains("Fixture apple pie"))
                }
            } finally {
                shared?.let { uri ->
                    check(uri.authority == host.packageName + ".backups")
                    assertEquals(1, host.contentResolver.delete(uri, null, null))
                }
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    private fun pick(name: String, kitchen: Kitchen) {
        ui.onNodeWithText("Import recipes").performScrollTo().assertIsEnabled().performClick()
        // Keep system navigation outside the app. The operator or device
        // runner selects the named document, without a second UiAutomation.
        InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
            putString("stream", "\nChoose in Android Files: $name\n")
        })
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (kitchen.backupReview.value == null && SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(100)
        check(kitchen.backupReview.value != null) { "Expected the generated recipe in Android Files" }
    }

    @Test fun exportThenReopenWithAndroidFiles() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("recipeExport") == "true")
        val host = ui.activity
        val number = kotlin.random.Random.nextInt(10_000_000, 100_000_000)
        val name = "Soup$number.json"
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        FixtureApplication(host.application, key).use { app ->
            val recipe = Recipe(title = "Fixture pea soup $number", notes = "Mint leaves",
                ingredients = listOf(Ingredient("Peas", 2.5, "cups", "frozen", "private mapping")),
                steps = listOf(RecipeStep("Blend")), favorited = true, proteinGrams = 7.5)
            KitchenStore(app, key).use { db ->
                val image = android.graphics.Bitmap.createBitmap(120, 90, android.graphics.Bitmap.Config.ARGB_8888)
                image.eraseColor(0xff629552.toInt())
                val digest = db.photos.stage(PhotoCodec.encode(image))
                image.recycle()
                db.photos.attach(digest)
                db.saveRecipe(recipe.copy(photo = digest))
            }
            screen(app) { kitchen, await ->
                await("Export recipes")
                ui.onNodeWithText("Export recipes").performScrollTo().assertIsEnabled().performClick()
                InstrumentationRegistry.getInstrumentation().sendStatus(1, Bundle().apply {
                    putString("stream", "\nSave in Downloads: $name\n")
                })
                val deadline = SystemClock.elapsedRealtime() + 90_000
                while (SystemClock.elapsedRealtime() < deadline &&
                    kitchen.backupStatus.value?.second?.startsWith("Exported") != true) SystemClock.sleep(100)
                await("Exported 1 recipe.")
                assertEquals(1, kitchen.state.value.pending)
                pick(name, kitchen)
                await("Add 1 recipe?")
                ui.onNodeWithText(recipe.title).assertExists()
                ui.onNodeWithText("Add recipes").performClick()
                await("Imported 1 recipe.")
                assertEquals(2, kitchen.state.value.pending)
            }
            KitchenStore(app, key).use { db ->
                val rows = db.recipes()
                assertEquals(2, rows.size)
                assertTrue(rows.single { it.id == recipe.id }.favorited)
                val copy = rows.single { it.id != recipe.id }
                assertFalse(copy.favorited)
                assertEquals(recipe.title, copy.title)
                assertEquals(recipe.notes, copy.notes)
                assertEquals(recipe.proteinGrams, copy.proteinGrams)
                assertEquals(2.5, copy.ingredients.single().quantity)
                assertEquals("", copy.ingredients.single().mappingLabel)
                assertEquals("Blend", copy.steps.single().text)
                val image = PhotoCodec.decode(requireNotNull(db.photos.read(requireNotNull(copy.photo))), 120)
                assertEquals(120, image.width)
                image.recycle()
            }
        }
        assertFalse(host.getDatabasePath(key.database).exists())
    }

    @Test fun reviewAndImportFromDownloads() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("recipePicker") == "true")
        val host = ui.activity
        val resolver = host.contentResolver
        val number = kotlin.random.Random.nextInt(10_000_000, 100_000_000)
        val name = "Soup$number.json"
        val recipe = Recipe(title = "Fixture lentil soup $number", notes = "Simmer gently",
            ingredients = listOf(Ingredient("Lentils", 1.25, "cups")), steps = listOf(RecipeStep("Stir")))
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            // Downloads may rename a conflicting filename. Never prompt
            // for a different document that happens to have the same name.
            check(resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { it.moveToFirst() && it.getString(0) == name } == true)
            val output = requireNotNull(resolver.openOutputStream(uri))
            assertEquals(0, RecipeBackup.write(listOf(recipe), output) { null })
            assertEquals(1, resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null))
            FixtureApplication(host.application, key).use { app ->
                screen(app) { kitchen, await ->
                    await("Import recipes")
                    pick(name, kitchen)
                    await("Add 1 recipe?")
                    ui.onNodeWithText(recipe.title).assertExists()
                    assertTrue(kitchen.state.value.recipes.isEmpty())
                    ui.onNodeWithText("Cancel").performClick()
                    await("Import recipes")
                    assertEquals(0, kitchen.state.value.pending)
                    pick(name, kitchen)
                    await("Add 1 recipe?")
                    ui.onNodeWithText(recipe.title).assertExists()
                    ui.onNodeWithText("Add recipes").performClick()
                    await("Imported 1 recipe.")
                    assertEquals(1, kitchen.state.value.pending)
                }
                KitchenStore(app, key).use { db ->
                    val row = db.recipes().single()
                    assertNotEquals(recipe.id, row.id)
                    assertEquals(recipe.title, row.title)
                    assertEquals(recipe.notes, row.notes)
                    assertEquals(1.25, row.ingredients.single().quantity)
                    assertEquals("Stir", row.steps.single().text)
                    assertEquals(1, CloudSync(db, Placement(app.assets)).pending())
                }
            }
            assertFalse(host.getDatabasePath(key.database).exists())
        } finally {
            assertEquals(1, resolver.delete(uri, null, null))
        }
    }
}
