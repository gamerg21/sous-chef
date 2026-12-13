package com.georgevina.souschef

import android.graphics.Bitmap
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// Only generated databases, a private temporary file and synthetic recipes.
// No app launch, network, account selection or permission changes.
@RunWith(AndroidJUnit4::class)
class RecipeBackupDeviceTest {
    @Test fun privateShareUsesASingleReadOnlyDocumentWithExpiry() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val recipe = Recipe(title = "Backup soup", notes = "Garlic", communityAuthor = "private")
        RecipeExport.create(app, "local", listOf(recipe)) { null }.use { export ->
            val chooser = export.chooser(app)
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            @Suppress("DEPRECATION")
            val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("application/json", send.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
            assertEquals(1, send.clipData!!.itemCount)
            val uri = send.clipData!!.getItemAt(0).uri!!
            @Suppress("DEPRECATION")
            assertEquals(uri, send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
            assertEquals(app.packageName + ".backups", uri.authority)
            val resolver = app.contentResolver
            assertEquals("application/json", resolver.getType(uri))
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals(export.name, it.getString(0))
            }
            val json = resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            assertTrue(json.contains("Garlic"))
            assertFalse(json.contains(recipe.id) || json.contains("private"))
            assertThrows(java.io.FileNotFoundException::class.java) { resolver.openOutputStream(uri)?.close() }
            val file = File(app.cacheDir, "recipe-backups/" + export.id + ".json")
            assertTrue(file.setLastModified(System.currentTimeMillis() - 3_601_000L))
            assertThrows(java.io.FileNotFoundException::class.java) { resolver.openInputStream(uri)?.close() }
            var opened = false
            assertThrows(IllegalStateException::class.java) {
                export.save { opened = true; java.io.ByteArrayOutputStream() }
            }
            assertFalse(opened)
        }
    }

    @Test fun portableBackupKeepsExistingRowsAndQueuesOnlyConfirmedCopiesOffline() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val file = File.createTempFile("fixture-", ".json", app.cacheDir)
        val rules = Placement(app.assets)
        try {
            val bitmap = Bitmap.createBitmap(1440, 720, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff56844c.toInt())
            val bytes = PhotoCodec.encode(bitmap)
            bitmap.recycle()
            val row = Recipe(title = "Fixture soup", notes = "Season\nthen chill", photo = photoDigest(bytes),
                ingredients = listOf(Ingredient("Rice", 1.25, "cups", "cooked", "private")),
                steps = listOf(RecipeStep("Stir")), favorited = true)
            KitchenStore(app, key).use { db ->
                db.photos.attach(db.photos.stage(bytes))
                db.saveRecipe(row)
                assertEquals(0, RecipeBackup.write(db.recipes(), file.outputStream(), db.photos::read))
                assertFalse(file.readText().contains(row.id))
                assertFalse(file.readText().contains("private"))
                fun preview() = RecipeBackup.review(db.backupScope, file.inputStream(), app.cacheDir)
                preview().use { assertEquals(1, it.count) }
                assertEquals(listOf(row), db.recipes())
                assertEquals(1, CloudSync(db, rules).pending())
                preview().use { review ->
                    file.writeText("""[{"title":"Changed after review"}]""")
                    review.applyTo(db)
                }
                file.writeText("""[{"title":"Truncated"}""")
                assertTrue(runCatching { preview().close() }.isFailure)
            }
            KitchenStore(app, key).use { db ->
                val rows = db.recipes()
                assertEquals(2, rows.size)
                assertTrue(row in rows)
                val added = rows.single { it.id != row.id }
                assertEquals(row.title, added.title)
                assertEquals(row.notes, added.notes)
                assertEquals(1.25, added.ingredients.single().quantity)
                assertEquals("", added.ingredients.single().mappingLabel)
                assertFalse(added.favorited)
                assertEquals("Stir", added.steps.single().text)
                val photo = db.photos.read(added.photo!!)!!
                assertEquals(1024, PhotoCodec.decode(photo, 1024).width)
                assertEquals(2, CloudSync(db, rules).pending())
            }
        } finally {
            file.delete()
            app.deleteDatabase(key.database)
        }
    }
}
