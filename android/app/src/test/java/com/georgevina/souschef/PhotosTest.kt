package com.georgevina.souschef

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.core.content.FileProvider
import java.io.File
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PhotosTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val guest = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
    private fun image(color: Int) = PhotoCodec.encode(Bitmap.createBitmap(72, 96, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) })

    @Test fun cameraOnlyGrantsCaptureDirectoryAndImportRotatesAndDropsMetadata() {
        val file = File(File(app.cacheDir, "camera").apply { mkdirs() }, "test.jpg")
        file.outputStream().use { Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "6")
            setAttribute(ExifInterface.TAG_ARTIST, "fixture")
            saveAttributes()
        }
        val authority = app.packageName + ".camera"
        // Robolectric gives each test a new cache root but may reuse the
        // provider class. Attach the manifest provider to this application.
        FileProvider().attachInfo(app, requireNotNull(app.packageManager.resolveContentProvider(authority, 0)))
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(app, authority, File(app.cacheDir, "other.jpg"))
        }
        val uri = FileProvider.getUriForFile(app, authority, file)
        val bytes = app.contentResolver.openInputStream(uri)!!.use { PhotoCodec.fromStream(it, app.cacheDir) }
        val decoded = PhotoCodec.decode(bytes, 1600)
        assertEquals(800, decoded.width)
        assertEquals(1600, decoded.height)
        assertNull(ExifInterface(bytes.inputStream()).getAttribute(ExifInterface.TAG_ARTIST))
        assertThrows(IllegalArgumentException::class.java) {
            PhotoCodec.fromStream(byteArrayOf(1, 2, 3).inputStream(), app.cacheDir)
        }
    }

    @Test fun sharedBytesSurviveReopenAndAreOnlyCollectedWhenUnusedInThatKitchen() {
        val image = image(Color.BLUE)
        val key = photoDigest(image)
        KitchenStore(app).use { db ->
            assertEquals(key, db.photos.stage(image))
            db.photos.attach(key)
            db.save(Food(name = "Melon", photo = key))
            db.saveRecipe(Recipe(title = "Salad", photo = key))
        }
        KitchenStore(app, guest).use { assertNull(it.photos.read(key)) }
        KitchenStore(app).use { db ->
            assertEquals(key, db.items().single().photo)
            assertEquals(key, db.recipes().single().photo)
            assertNull(db.items().single().asPurchase().photo)
            db.remove(db.items().single())
            db.photos.prune(db.items(), db.recipes())
            assertArrayEquals(image, db.photos.read(key))
            db.saveRecipe(db.recipes().single().copy(photo = null))
            db.photos.prune(db.items(), db.recipes())
            assertNull(db.photos.read(key))
            db.photos.stage(image)
            db.photos.prune(db.items(), db.recipes(), Long.MAX_VALUE)
            assertNull(db.photos.read(key))
        }
    }

    @Test fun householdDownloadsValidatesAndPatchesOnlyChangedPhotos() {
        val first = image(Color.GREEN)
        val second = image(Color.RED)
        var provided = second
        var stages = 0
        var downloads = 0
        val remote = CloudRecords.food(Food(name = TEST_MARKER, photo = photoDigest(first))).copy(tag = "v1").wire()
        val transport = object : CloudTransport {
            override val environment = "development"
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", guest.account)
                "shared/changes/zone" -> JSONObject().put("zones", JSONArray().put(JSONObject()
                    .put("zoneID", body.getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID"))
                    .put("records", JSONArray().put(remote)).put("moreComing", false)))
                "shared/photos/read" -> {
                    downloads++
                    assertEquals(photoDigest(first), body.getString("digest"))
                    JSONObject().put("data", Base64.getEncoder().encodeToString(provided))
                }
                "shared/photos/stage" -> {
                    stages++
                    assertArrayEquals(second, Base64.getDecoder().decode(body.getString("data")))
                    JSONObject().put("digest", body.getString("digest"))
                }
                "shared/records/modify" -> {
                    val fields = body.getJSONArray("operations").getJSONObject(0).getJSONObject("record").getJSONObject("fields")
                    if (fields.has("notes")) assertFalse(fields.has("photo"))
                    if (fields.has("photo")) {
                        assertEquals("ASSET", fields.getJSONObject("photo").getString("type"))
                        if (fields.getJSONObject("photo").isNull("value")) remote.getJSONObject("fields").remove("photo")
                    }
                    for (key in fields.keys()) if (!fields.getJSONObject(key).isNull("value"))
                        remote.getJSONObject("fields").put(key, fields.get(key))
                    remote.put("recordChangeTag", newId())
                    JSONObject().put("records", JSONArray().put(remote))
                }
                else -> error("Unexpected call")
            }
        }
        val gateway = CloudKitGateway(guest, transport)
        KitchenStore(app, guest).use { db ->
            val sync = CloudSync(db, Placement(app.assets))
            assertEquals("PHOTO_MISMATCH", assertThrows(CloudFailure::class.java) { sync.sync(gateway) }.code)
            assertTrue(db.items().isEmpty())
            provided = first
            assertEquals(0, sync.sync(gateway))
            val row = db.items().single()
            assertArrayEquals(first, db.photos.read(requireNotNull(row.photo)))
            db.save(row.copy(note = "Use soon"))
            assertEquals(1, sync.sync(gateway))
            assertEquals(2, downloads)
            assertEquals(0, stages)
            db.save(db.items().single().copy(photo = db.photos.stage(second)))
            assertEquals(1, sync.sync(gateway))
            assertEquals(photoDigest(second), remote.getJSONObject("fields").getJSONObject("photo").getString("value"))
            db.save(db.items().single().copy(photo = null))
            assertEquals(1, sync.sync(gateway))
            assertFalse(remote.getJSONObject("fields").has("photo"))
            assertEquals(1, stages)
            assertEquals(0, sync.pending())
        }
    }

    private inner class DeferredBridge(val key: HouseholdKey = guest) : CloudTransport {
        override val environment = "development"
        private val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "guard").wire()
        var recipe = Recipe(title = "Lunch")
        var version = "v1"
        var bytes = image(Color.BLUE)
        var downloads = 0
        var reply: JSONObject.() -> Unit = {}
        var lastPage: (JSONObject) -> JSONArray = { JSONArray().put(it) }

        override fun request(path: String, body: JSONObject): JSONObject = when (path) {
            "public/users/caller" -> JSONObject().put("userRecordName", key.account)
            "shared/changes/zone" -> {
                assertEquals(true, body.getBoolean("deferPhotos"))
                val zone = body.getJSONArray("zones").getJSONObject(0)
                val first = !zone.has("syncToken")
                val row = CloudRecords.recipe(recipe).copy(tag = if (first) "earlier" else version).wire()
                row.getJSONObject("fields").remove("photo")
                row.put("deferredPhoto", true)
                val rows = if (first) JSONArray().put(marker).put(row) else lastPage(row)
                JSONObject().put("zones", JSONArray().put(JSONObject()
                    .put("zoneID", zone.getJSONObject("zoneID")).put("records", rows)
                    .put("moreComing", first).put("syncToken", "second")))
            }
            "shared/photos/read" -> {
                downloads++
                assertEquals(3, body.length())
                assertEquals(recipe.id, body.getString("recordName"))
                assertEquals("Recipe", body.getString("recordType"))
                assertEquals(version, body.getString("recordChangeTag"))
                JSONObject(body.toString()).put("digest", photoDigest(bytes))
                    .put("data", Base64.getEncoder().encodeToString(bytes)).apply(reply)
            }
            "shared/records/modify" -> throw java.io.IOException("Lost reply")
            else -> error("Unexpected $path")
        }
    }

    @Test fun onlySurvivingVersionsWithVerifiedOfflinePhotosSkipDownload() {
        val bridge = DeferredBridge()
        fun pull(key: HouseholdKey = guest, simulateLoss: Boolean = false) {
            KitchenStore(app, key).use { db ->
                if (simulateLoss) db.writableDatabase.delete("photos", "digest=?", arrayOf(photoDigest(bridge.bytes)))
                val sync = CloudSync(db, Placement(app.assets))
                assertEquals(0, sync.sync(CloudKitGateway(key, bridge)))
                val digest = requireNotNull(db.recipes().single().photo)
                assertArrayEquals(bridge.bytes, db.photos.read(digest))
                assertEquals(0, sync.pending())
            }
        }
        pull()
        pull()
        assertEquals(1, bridge.downloads)
        pull(simulateLoss = true)
        assertEquals(2, bridge.downloads)
        pull(guest.copy(owner = "different"))
        assertEquals(3, bridge.downloads)
        bridge.version = "v2"
        bridge.bytes = image(Color.RED)
        pull()
        pull()
        assertEquals(4, bridge.downloads)
        bridge.lastPage = { JSONArray().put(JSONObject().put("recordName", bridge.recipe.id).put("deleted", true)) }
        KitchenStore(app, guest).use { db ->
            assertEquals(0, CloudSync(db, Placement(app.assets)).sync(CloudKitGateway(guest, bridge)))
            assertTrue(db.recipes().isEmpty())
            assertEquals(4, bridge.downloads)
        }
    }

    @Test fun oldPhotoBaselinesDownloadOnceToConfirmTheirDigest() {
        val bridge = DeferredBridge()
        KitchenStore(app, guest).use { db ->
            val sync = CloudSync(db, Placement(app.assets))
            val gateway = CloudKitGateway(guest, bridge)
            sync.sync(gateway)
            val legacy = CloudRecords.recipe(db.recipes().single()).copy(tag = bridge.version).cached()
            db.writableDatabase.execSQL("UPDATE cloud_base SET fields=? WHERE id=?",
                arrayOf(legacy.toString(), bridge.recipe.id))
            repeat(2) { assertEquals(0, sync.sync(gateway)) }
            assertEquals(2, bridge.downloads)
        }
    }

    @Test fun recoveredWritePausedByCheckoutCannotPairAnOldPhotoWithANewerVersion() {
        val bridge = DeferredBridge()
        val line = CloudRecords.food(Food(name = "Tea", shopping = true, checked = true)).copy(tag = "tea")
        bridge.lastPage = { JSONArray().put(it).put(line.wire()) }
        val gateway = CloudKitGateway(guest, bridge)
        KitchenStore(app, guest).use { db ->
            val sync = CloudSync(db, Placement(app.assets))
            sync.sync(gateway)
            db.saveRecipe(db.recipes().single().copy(title = "Dinner"))
            assertThrows(java.io.IOException::class.java) { sync.sync(gateway) }
            assertTrue(sync.awaitingReceipt())
            db.putAway()
            // Apple accepted our title, then another cook replaced the image.
            bridge.recipe = bridge.recipe.copy(title = "Dinner")
            bridge.version = "later"
            bridge.bytes = image(Color.RED)
            bridge.lastPage = { JSONArray().put(it) }
            assertThrows(CheckoutConflict::class.java) { sync.sync(gateway) }
            assertFalse(sync.awaitingReceipt())
            assertNotEquals(photoDigest(bridge.bytes), db.recipes().single().photo)
        }
        KitchenStore(app, guest).use { db ->
            db.resolveCheckout(db.checkoutReviews().single(), false)
            val sync = CloudSync(db, Placement(app.assets))
            assertEquals(0, sync.sync(gateway))
            assertEquals(photoDigest(bridge.bytes), db.recipes().single().photo)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun deferredPhotoMismatchPreservesOfflineEditsEvenWhenTheClaimedDigestIsCached() {
        val bridge = DeferredBridge()
        KitchenStore(app, guest).use { db ->
            val sync = CloudSync(db, Placement(app.assets))
            val gateway = CloudKitGateway(guest, bridge)
            sync.sync(gateway)
            val saved = db.recipes().single().copy(title = "Offline")
            db.saveRecipe(saved)
            bridge.version = "v2"
            val original = bridge.bytes
            bridge.bytes = image(Color.RED)
            for (invalid in listOf<JSONObject.() -> Unit>(
                { put("recordName", newId()) }, { put("recordType", "PantryItem") },
                { put("recordChangeTag", "v1") }, { put("digest", photoDigest(original)) },
                { put("data", "%%%") }
            )) {
                bridge.reply = invalid
                assertEquals("PHOTO_MISMATCH", assertThrows(CloudFailure::class.java) { sync.sync(gateway) }.code)
                assertEquals(saved, db.recipes().single())
                assertArrayEquals(original, db.photos.read(requireNotNull(saved.photo)))
                assertEquals(1, sync.pending())
            }
            bridge.lastPage = { row ->
                row.getJSONObject("fields").put("photo", JSONObject().put("value", photoDigest(original)))
                JSONArray().put(row)
            }
            assertThrows(CloudFailure::class.java) { sync.sync(gateway) }
            assertEquals(6, bridge.downloads)
            assertEquals(saved, db.recipes().single())
        }
    }

    @Test fun recipeProjectionRetainsDigestsAndRejectsSignedUrls() {
        val recipe = Recipe(title = "Salad", photo = photoDigest(image(Color.GREEN)))
        val wire = CloudRecords.recipe(recipe).wire()
        assertEquals(recipe, CloudRecords.toRecipe(CloudRecords.fromWire(wire)))
        wire.getJSONObject("fields").getJSONObject("photo").put("value", JSONObject().put("downloadURL", "private"))
        assertThrows(IllegalArgumentException::class.java) { CloudRecords.fromWire(wire) }
    }
}
