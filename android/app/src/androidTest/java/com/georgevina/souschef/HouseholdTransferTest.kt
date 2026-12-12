package com.georgevina.souschef

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Base64
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

// No network, preferences, default kitchen or existing household is used.
// The simulated tab runs on a separate thread to exercise frame backpressure.
@RunWith(AndroidJUnit4::class)
class HouseholdTransferTest {
    @Test fun sharedPhotoOfflineEditAndLostWriteReceipt() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val placement = Placement(app.assets)
        val pixels = IntArray(512 * 512)
        val random = Random(42)
        for (i in pixels.indices) pixels[i] = random.nextInt() or 0xff000000.toInt()
        val bitmap = Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888)
        val bytes = PhotoCodec.encode(bitmap)
        bitmap.recycle()
        assertTrue(bytes.size > 32768)
        val photo = photoDigest(bytes)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "v1")
        val recipe = CloudRecords.recipe(Recipe(title = "Soup", photo = photo)).copy(tag = "v2")
        val rows = JSONArray().put(marker.wire()).put(recipe.wire())
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val offline = Food(name = "Peppers", shopping = true)
        val worker = Executors.newSingleThreadExecutor()
        var writes = 0
        var reads = 0

        fun transfer(first: Boolean, interrupt: Boolean = false) {
            lateinit var peer: TabMessages
            val phone = TabMessages { peer.accept(it) }
            peer = TabMessages { phone.accept(it) }
            val channel = TabExchange(CloudSite.Development, if (first) null else key, phone)
            val tab = worker.submit {
                peer.send(JSONObject().put("sequence", 0).put("shared", true).put("resume", !first)
                    .put("environment", key.environment).put("zone", key.zone).put("account", key.account)
                    .apply { if (first) put("owner", key.owner) })
                while (true) {
                    val command = peer.receive(8)
                    if (command.optBoolean("done")) {
                        assertTrue(command.getBoolean("success"))
                        break
                    }
                    val body = command.getJSONObject("body")
                    val response = JSONObject()
                    when (val path = command.getString("path")) {
                        "public/users/caller" -> response.put("userRecordName", key.account)
                        "shared/changes/zone" -> {
                            val id = body.getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                            assertEquals(key.owner, id.getString("ownerRecordName"))
                            assertEquals(TEST_ZONE, id.getString("zoneName"))
                            response.put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                                .put("records", rows).put("moreComing", false)))
                        }
                        "shared/photos/read" -> {
                            assertEquals(photo, body.getString("digest"))
                            reads++
                            response.put("data", Base64.getEncoder().encodeToString(bytes))
                        }
                        "shared/records/modify" -> {
                            assertTrue(interrupt && body.getBoolean("atomic"))
                            val ops = body.getJSONArray("operations")
                            assertEquals(1, ops.length())
                            val create = ops.getJSONObject(0)
                            assertEquals("create", create.getString("operationType"))
                            val item = create.getJSONObject("record")
                            assertEquals(offline.id, item.getString("recordName"))
                            rows.put(item.put("recordChangeTag", "v3"))
                            writes++
                            phone.fail("CHANNEL_CLOSED")
                            break
                        }
                        else -> error("Unexpected request $path")
                    }
                    peer.send(JSONObject().put("sequence", command.getInt("sequence")).put("response", response))
                }
            }
            try {
                val api = channel.open()
                assertEquals(key, api.key)
                KitchenStore(app, key).use { db ->
                    val sync = CloudSync(db, placement)
                    if (interrupt) {
                        assertEquals(1, sync.pending())
                        val failure = assertThrows(CloudFailure::class.java) { sync.sync(api) }
                        assertEquals("CHANNEL_CLOSED", failure.code)
                    } else {
                        assertEquals(0, sync.sync(api))
                        assertEquals(0, sync.pending())
                        assertArrayEquals(bytes, db.photos.read(photo))
                        assertEquals("Soup", db.recipes().single().title)
                        if (!first) assertEquals("Peppers", db.items().single { it.shopping }.name)
                        channel.finish(true)
                    }
                }
                tab.get(10, TimeUnit.SECONDS)
            } finally {
                channel.close()
                peer.fail("CANCELLED")
            }
        }
        try {
            transfer(first = true)
            KitchenStore(app, key).use { db ->
                assertEquals(photo, db.recipes().single().photo)
                db.save(offline)
            }
            transfer(first = false, interrupt = true)
            transfer(first = false)
            assertEquals(1, reads)
            assertEquals(1, writes)
        } finally {
            worker.shutdownNow()
            app.deleteDatabase(key.database)
        }
    }

    @Test fun offlineChangeBlocksLeaveAndLostConfirmationPreservesCache() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val placement = Placement(app.assets)
        val marker = Food(name = TEST_MARKER)
        val offline = Food(name = "Test shallots", shopping = true)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        var leaves = 0
        var writes = 0
        var revoked = false
        val rows = JSONArray().put(CloudRecords.food(marker).copy(tag = "m").wire())
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", key.account)
                "shared/changes/zone" -> {
                    val page = JSONObject().put("zoneID", zone)
                    if (revoked) page.put("serverErrorCode", "ZONE_NOT_FOUND")
                    else page.put("records", rows).put("moreComing", false)
                    JSONObject().put("zones", JSONArray().put(page))
                }
                "shared/records/modify" -> {
                    writes++
                    val ops = body.getJSONArray("operations")
                    assertEquals(1, ops.length())
                    val op = ops.getJSONObject(0)
                    assertEquals("create", op.getString("operationType"))
                    val record = op.getJSONObject("record").put("recordChangeTag", "s")
                    assertEquals(offline.id, record.getString("recordName"))
                    rows.put(record)
                    JSONObject().put("records", JSONArray().put(record))
                }
                "shared/household/leave" -> {
                    leaves++
                    val id = body.getJSONObject("zoneID")
                    assertEquals(1, body.length())
                    assertEquals(key.owner, id.getString("ownerRecordName"))
                    assertEquals(TEST_ZONE, id.getString("zoneName"))
                    if (leaves == 1) throw CloudFailure("CHANNEL_CLOSED")
                    revoked = true
                    JSONObject().put("zoneID", zone).put("account", key.account).put("left", true)
                }
                else -> error("Unexpected path $path")
            }
        }
        fun leave(db: KitchenStore) = CloudSync(db, placement).leave(CloudKitGateway(key, transport, leaving = true))
        fun sync(db: KitchenStore) = CloudSync(db, placement).sync(CloudKitGateway(key, transport))
        try {
            KitchenStore(app, key).use { db ->
                assertEquals(0, sync(db))
                db.save(offline)
            }
            KitchenStore(app, key).use { db ->
                assertEquals("UNSENT_CHANGES", assertThrows(CloudFailure::class.java) { leave(db) }.code)
                assertEquals(0, leaves)
                assertEquals(0, writes)
                assertEquals(1, sync(db))
                assertEquals("LEAVE_UNCONFIRMED", assertThrows(CloudFailure::class.java) { leave(db) }.code)
            }
            KitchenStore(app, key).use { db ->
                assertEquals(offline.id, db.items().single { it.shopping }.id)
                assertEquals(0, sync(db))
                leave(db)
                assertEquals(key, assertThrows(SharedZoneRemoved::class.java) { sync(db) }.household)
                assertEquals(2, leaves)
                assertEquals(1, writes)
                assertEquals(2, rows.length())
            }
        } finally {
            app.deleteDatabase(key.database)
        }
    }
}
