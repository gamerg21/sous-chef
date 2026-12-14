package com.georgevina.souschef

import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import java.util.TimeZone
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
    @Test fun bringKitchenKeepsOriginalCopiesPhotoOnceAndRecoversLostReply() = copyLocal(shared = true)

    @Test fun ownerKeepsLocalOriginalAndRecoversPhotoAndMealAfterLostReply() = copyLocal(shared = false)

    private fun copyLocal(shared: Boolean) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val account = newId()
        val key = HouseholdKey(account, if (shared) newId() else account, TEST_ZONE, shared, "development")
        val name = "fixture-${newId()}.db"
        val isolated = object : ContextWrapper(app) {
            override fun getDatabasePath(db: String) = app.getDatabasePath(name)
            override fun openOrCreateDatabase(db: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                app.openOrCreateDatabase(name, mode, factory)
            override fun openOrCreateDatabase(db: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                              handler: DatabaseErrorHandler?) =
                app.openOrCreateDatabase(name, mode, factory, handler)
        }
        check(!app.getDatabasePath(key.database).exists() && !app.getDatabasePath(name).exists())
        val rules = Placement(app.assets)
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff438765.toInt())
        val bytes = PhotoCodec.encode(bitmap)
        bitmap.recycle()
        val digest = photoDigest(bytes)
        val recipe = Recipe(title = "Fixture soup", photo = digest, notes = "Keep chilled")
        val food = Food(name = "Fixture kale", photo = digest, quantity = "2.350".toBigDecimal())
        val meal = PlannedMeal(recipe.id, java.time.LocalDate.parse("2031-07-03"))
        val existing = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "before")
        val rows = mutableMapOf(existing.id to existing)
        var uploads = 0
        var writes = 0
        val server = object : CloudGateway {
            override val key = key
            override fun snapshot() = rows.toMap()
            override fun uploadPhoto(digest: String, bytes: ByteArray) {
                assertEquals(recipe.photo, digest)
                assertEquals(digest, photoDigest(bytes))
                uploads++
            }
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(3, operations.size)
                for (op in operations) {
                    assertEquals("create", op.kind)
                    assertNull(rows.put(op.record.id, op.record.copy(tag = newId())))
                }
                writes++
                throw CloudFailure("CHANNEL_CLOSED")
            }
        }
        try {
            KitchenStore(isolated).use { local ->
                assertEquals(app.getDatabasePath(name).absolutePath, local.writableDatabase.path)
                local.photos.attach(local.photos.stage(bytes))
                local.saveRecipe(recipe)
                local.save(food)
                local.saveMeal(meal)
                KitchenStore(app, key).use { member ->
                    val sync = CloudSync(member, rules)
                    sync.sync(server)
                    val transfer = KitchenTransfer(local, member, rules)
                    val review = transfer.review()
                    assertEquals(setOf(digest), review.photos)
                    assertEquals(0, sync.pending())
                    assertNull(member.photos.read(digest))
                    transfer.confirm(review)
                    assertEquals(3, sync.pending())
                    assertEquals(SyncOverview(3, 0, 0, false), member.syncOverview(rules))
                    assertEquals(0, writes)
                }
            }
            KitchenStore(app, key).use { member ->
                assertArrayEquals(bytes, member.photos.read(digest))
                assertEquals(member.recipes().single().id, member.meals().single().recipeId)
                assertNotEquals(recipe.id, member.recipes().single().id)
                val sync = CloudSync(member, rules)
                assertEquals("CHANNEL_CLOSED", assertThrows(CloudFailure::class.java) { sync.sync(server) }.code)
                assertTrue(sync.awaitingReceipt())
                assertEquals(SyncOverview(3, 0, 0, true), member.syncOverview(rules))
            }
            KitchenStore(isolated).use { local ->
                assertEquals(listOf(recipe), local.recipes())
                assertEquals(listOf(food), local.items())
                assertEquals(listOf(meal), local.meals())
                assertArrayEquals(bytes, local.photos.read(digest))
                KitchenStore(app, key).use { member ->
                    val sync = CloudSync(member, rules)
                    assertEquals(0, sync.sync(server))
                    assertFalse(sync.awaitingReceipt())
                    assertEquals(SyncOverview(0, 0, 0, false), member.syncOverview(rules))
                    assertEquals(0, KitchenTransfer(local, member, rules).review().total)
                    assertEquals(1, uploads)
                    assertEquals(1, writes)
                    assertEquals(4, rows.size)
                    assertEquals(existing, rows[existing.id])
                }
            }
        } finally {
            app.deleteDatabase(name)
            app.deleteDatabase(key.database)
        }
    }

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
            val code = "Fixture_${newId()}"
            val invite = if (!first) null else requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#$code"))
            val channel = TabExchange(CloudSite.Development, if (first) null else key, phone, invitation = invite)
            assertFalse(channel.startMessage().contains(code))
            assertEquals(if (first) "invite" else "guest", JSONObject(channel.startMessage()).getString("mode"))
            val tab = worker.submit {
                if (first) {
                    peer.send(JSONObject().put("sequence", 0).put("invitation", true)
                        .put("environment", key.environment).put("zone", key.zone).put("account", key.account))
                    val response = peer.receive(8)
                    assertEquals(1, response.length())
                    assertTrue(response.getString("invitation") == code)
                }
                peer.send(JSONObject().put("sequence", 0).put("shared", true).put("resume", !first)
                    .put("environment", key.environment).put("zone", key.zone).put("account", key.account)
                    .apply { if (first) put("owner", key.owner).put("reviewLocal", true) })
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
                            assertTrue(body.getBoolean("includePeople"))
                            val people = JSONArray().put(JSONObject().put("owner", true).put("me", false)
                                .put("invited", false).put("name", "Fixture owner"))
                                .put(JSONObject().put("owner", false).put("invited", false).put("me", true))
                            response.put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                                .put("records", rows).put("people", people).put("moreComing", false)))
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
                            // Close before the saved record reaches Android. A late
                            // success from this port must not settle the journal.
                            phone.accept("sc1:closed")
                            peer.send(JSONObject().put("sequence", command.getInt("sequence"))
                                .put("response", JSONObject().put("records", JSONArray().put(item))))
                            break
                        }
                        else -> error("Unexpected request $path")
                    }
                    peer.send(JSONObject().put("sequence", command.getInt("sequence")).put("response", response))
                }
            }
            try {
                val api = channel.open()
                assertEquals(if (first) true else null, channel.reviewLocal)
                assertEquals(key, api.key)
                KitchenStore(app, key).use { db ->
                    val sync = CloudSync(db, placement)
                    if (interrupt) {
                        assertEquals(1, sync.pending())
                        val failure = assertThrows(CloudFailure::class.java) { sync.sync(api) }
                        assertEquals("CHANNEL_CLOSED", failure.code)
                        assertTrue(sync.awaitingReceipt())
                        assertEquals(offline.name, db.items().single { it.shopping }.name)
                    } else {
                        assertEquals(0, sync.sync(api))
                        assertEquals(0, sync.pending())
                        assertEquals("Fixture owner", api.people?.first()?.name)
                        assertEquals("You", api.people?.last()?.name)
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

    @Test fun duplicateGroceriesCommitByPageAndRecoverTheLastPairOnce() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val lines = List(101) { Food(name = "Fixture grocery $it", shopping = true, createdAt = 1) }
        val duplicates = lines.associate { line ->
            line.id to line.copy(id = newId(), createdAt = 2, quantity = 3.toBigDecimal(), note = "Family")
        }
        val remote = duplicates.values.associate { it.id to CloudRecords.food(it).copy(tag = "v1") }.toMutableMap()
        var writes = 0
        var last = ""
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = remote.toMap()
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(if (++writes == 1) 200 else 2, operations.size)
                val creates = operations.filter { it.kind == "create" }.map { it.record }
                val deletes = operations.filter { it.kind == "delete" }.map { it.record }
                assertEquals(creates.map { duplicates.getValue(it.id).id }.toSet(), deletes.map { it.id }.toSet())
                deletes.forEach { assertEquals(it, remote.remove(it.id)) }
                creates.forEach { remote[it.id] = it.copy(tag = "v2") }
                if (writes == 2) {
                    last = creates.single().id
                    throw java.io.IOException("Second page receipt lost")
                }
                return remote.toMap()
            }
        }
        try {
            KitchenStore(app, key).use { db ->
                lines.forEach(db::save)
                val sync = CloudSync(db, rules)
                assertThrows(java.io.IOException::class.java) { sync.sync(gateway) }
                assertEquals(2, writes)
                assertTrue(sync.awaitingReceipt())
                val remaining = db.items()
                assertEquals(102, remaining.size)
                assertEquals(100, remaining.count { it.id != last && it.createdAt == 1L && it.note == "Family" })
                assertEquals("", remaining.single { it.id == last }.note)
                assertTrue(remaining.any { it.id == duplicates.getValue(last).id })
            }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(gateway))
                assertEquals(2, writes)
                assertFalse(sync.awaitingReceipt())
                assertEquals(0, sync.pending())
                val rows = db.items()
                assertEquals(lines.map { it.id }.toSet(), rows.map { it.id }.toSet())
                assertTrue(rows.all { it.quantity.toInt() == 3 && it.note == "Family" })
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun simultaneousCheckOffSurvivesARejectedGroceryMergeAndLostRetryReceipt() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "marker")
        val mine = Food(name = "Milk", shopping = true, unit = "l", createdAt = 1, place = Place.Fridge)
        val other = mine.copy(id = newId(), createdAt = 2, quantity = 4.toBigDecimal(), note = "For cake")
        val records = mutableMapOf(marker.id to marker, other.id to CloudRecords.food(other).copy(tag = "old"))
        var writes = 0
        var reads = 0
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", key.account)
                "shared/changes/zone" -> {
                    reads++
                    assertFalse(body.getJSONArray("zones").getJSONObject(0).has("syncToken"))
                    JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                        .put("records", JSONArray(records.values.map { it.wire() })).put("moreComing", false)))
                }
                "shared/records/modify" -> {
                    assertTrue(body.getBoolean("atomic"))
                    assertFalse(body.toString().contains("openGroceries"))
                    val ops = body.getJSONArray("operations").let { list -> List(list.length()) { list.getJSONObject(it) } }
                    val create = ops.single { it.getString("operationType") == "create" }.getJSONObject("record")
                    assertEquals(mine.id, create.getString("recordName"))
                    val fields = create.getJSONObject("fields")
                    when (++writes) {
                        1 -> {
                            val deletion = ops.single { it.getString("operationType") == "delete" }.getJSONObject("record")
                            assertEquals(other.id, deletion.getString("recordName"))
                            assertEquals("old", deletion.getString("recordChangeTag"))
                            assertEquals(4, fields.getJSONObject("quantity").getInt("value"))
                            records[other.id] = CloudRecords.food(other.copy(checked = true)).copy(tag = "checked")
                            throw CloudFailure("WRITE_CONFLICT")
                        }
                        2 -> {
                            assertEquals(1, ops.size)
                            assertEquals(1, fields.getJSONObject("quantity").getInt("value"))
                            assertFalse(fields.has("note"))
                            records[mine.id] = CloudRecords.food(mine).copy(tag = "new")
                            throw java.io.IOException("Lost retry receipt")
                        }
                        else -> error("Repeated grocery write")
                    }
                }
                else -> error("Unexpected request")
            }
        }
        try {
            KitchenStore(app, key).use { it.save(mine) }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertThrows(java.io.IOException::class.java) { sync.sync(CloudKitGateway(key, transport)) }
                assertEquals(2, reads)
                assertEquals(2, writes)
                assertTrue(sync.awaitingReceipt())
            }
            KitchenStore(app, key).use { db ->
                val shopping = ShoppingList(db.items())
                assertEquals(mine, shopping.open.single())
                assertEquals(other.id, shopping.cart.single().id)
                assertEquals("For cake", shopping.cart.single().note)
                assertEquals(4, shopping.cart.single().quantity.toInt())
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(CloudKitGateway(key, transport)))
                assertFalse(sync.awaitingReceipt())
                assertEquals(0, sync.pending())
                assertEquals(2, writes)
                assertEquals(2, ShoppingList(db.items()).all.size)
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun mixedCloudReceiptPreservesLaterStockEditAcrossReopen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m")
        val rice = Food(name = "Rice", unit = "g", quantity = 500.toBigDecimal())
        val grocery = Food(name = "Oats", shopping = true)
        var stock = CloudRecords.food(rice).copy(tag = "v1")
        var line = CloudRecords.food(grocery).copy(tag = "g1")
        var writes = 0
        val bridge = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", key.account)
                "shared/changes/zone" -> JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                    .put("records", JSONArray().put(marker.wire()).put(stock.wire()).put(line.wire()))
                    .put("moreComing", false)))
                "shared/records/modify" -> {
                    assertTrue(body.getBoolean("atomic"))
                    val ops = body.getJSONArray("operations")
                    val changes = (0 until ops.length()).map { ops.getJSONObject(it).getJSONObject("record") }
                        .associateBy { it.getString("recordName") }
                    val edit = changes.getValue(rice.id)
                    assertEquals(stock.tag, edit.getString("recordChangeTag"))
                    val amount = edit.getJSONObject("fields").getJSONObject("quantity").getDouble("value")
                    when (++writes) {
                        1 -> {
                            assertEquals(setOf(rice.id, grocery.id), changes.keys)
                            assertEquals(425.0, amount, 0.0)
                            stock = CloudRecords.food(rice.copy(quantity = 425.toBigDecimal())).copy(tag = "v2")
                            line = CloudRecords.food(grocery.copy(checked = true)).copy(tag = "g2")
                            // Both changes landed, but a contradictory response cannot prove either outcome.
                            val error = JSONObject().put("recordName", rice.id).put("serverErrorCode", "CONFLICT")
                            JSONObject().put("records", JSONArray().put(error).put(line.wire()))
                        }
                        2 -> {
                            assertEquals(setOf(rice.id), changes.keys)
                            assertEquals(400.0, amount, 0.0)
                            stock = stock.copy(tag = "v4", fields = stock.fields + ("quantity" to amount))
                            JSONObject().put("records", JSONArray().put(stock.wire()))
                        }
                        else -> error("Stock was sent twice")
                    }
                }
                else -> error("Unexpected cloud operation")
            }
        }
        try {
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                sync.sync(CloudKitGateway(key, bridge))
                db.save(rice.copy(quantity = 425.toBigDecimal()))
                db.save(grocery.copy(checked = true))
                val issue = assertThrows(CloudFailure::class.java) { sync.sync(CloudKitGateway(key, bridge)) }
                assertEquals("UNCONFIRMED_WRITE", issue.code)
                assertTrue(sync.awaitingReceipt())
                assertEquals(1, writes)
            }
            stock = stock.copy(tag = "v3", fields = stock.fields + ("notes" to "Owner note"))
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertTrue(sync.awaitingReceipt())
                db.save(rice.copy(quantity = 400.toBigDecimal()))
                assertEquals(1, sync.sync(CloudKitGateway(key, bridge)))
                assertFalse(sync.awaitingReceipt())
            }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(CloudKitGateway(key, bridge)))
                assertEquals(2, writes)
                assertEquals("400 g", db.items().single { it.id == rice.id }.amount)
                assertEquals("Owner note", db.items().single { it.id == rice.id }.note)
                assertTrue(db.items().single { it.id == grocery.id }.checked)
                assertEquals(0, sync.pending())
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun ownerEditDuringStockUploadRebasesOnceThenRecoversLostReplyOffline() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m").wire()
        val rice = Food(name = "Rice", unit = "g", quantity = 500.toBigDecimal())
        var row = CloudRecords.food(rice).copy(tag = "v1")
        var reads = 0
        var writes = 0
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", key.account)
                "shared/changes/zone" -> {
                    reads++
                    assertFalse(body.getJSONArray("zones").getJSONObject(0).has("syncToken"))
                    JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                        .put("records", JSONArray().put(marker).put(row.wire())).put("moreComing", false)))
                }
                "shared/records/modify" -> {
                    assertTrue(body.getBoolean("atomic"))
                    val ops = body.getJSONArray("operations")
                    assertEquals(1, ops.length())
                    val change = ops.getJSONObject(0).getJSONObject("record")
                    assertEquals(row.id, change.getString("recordName"))
                    assertEquals(row.tag, change.getString("recordChangeTag"))
                    val patch = change.getJSONObject("fields")
                    assertEquals(setOf("quantity", "updatedAt"), patch.keys().asSequence().toSet())
                    val grams = patch.getJSONObject("quantity").getInt("value")
                    when (++writes) {
                        1 -> {
                            assertEquals(425, grams)
                            row = CloudRecords.food(rice.copy(quantity = 400.toBigDecimal(), note = "Owner")).copy(tag = "v2")
                            throw CloudFailure("WRITE_CONFLICT")
                        }
                        2 -> {
                            assertEquals(325, grams)
                            row = row.copy(tag = "v3", fields = row.fields + ("quantity" to grams.toDouble()))
                            throw java.io.IOException("Lost reply after merge")
                        }
                        else -> error("Repeated deduction")
                    }
                }
                else -> error("Unexpected request")
            }
        }
        try {
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(CloudKitGateway(key, transport)))
                db.save(rice.copy(quantity = 425.toBigDecimal()))
            }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertThrows(java.io.IOException::class.java) { sync.sync(CloudKitGateway(key, transport)) }
                assertEquals(3, reads)
                assertEquals(2, writes)
                assertTrue(sync.awaitingReceipt())
            }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                val saved = db.items().single { it.id == rice.id }
                assertEquals(325, saved.quantity.toInt())
                assertEquals("Owner", saved.note)
                assertEquals(0, sync.sync(CloudKitGateway(key, transport)))
                assertFalse(sync.awaitingReceipt())
                assertEquals(0, sync.pending())
                assertEquals(2, writes)
                assertEquals(325, db.items().single { it.id == rice.id }.quantity.toInt())
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun changingTimeZonesPreservesAppleTimestampAndOfflineExpiryAcrossLostReply() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m").wire()
        val day = LocalDate.parse("2030-03-10")
        val item = Food(name = "Ricotta", expires = day)
        val record = CloudRecords.food(item).copy(tag = "v1").wire()
        val fields = record.getJSONObject("fields")
        fun stamp() = fields.getJSONObject("expiresOn")
        val originalInstant = Instant.parse("2030-03-10T05:17:21Z").toEpochMilli()
        stamp().put("value", originalInstant)
        var writes = 0
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", key.account)
                "shared/changes/zone" -> JSONObject().put("zones", JSONArray().put(JSONObject()
                    .put("zoneID", zone).put("records", JSONArray().put(marker).put(record)).put("moreComing", false)))
                "shared/records/modify" -> {
                    assertTrue(body.getBoolean("atomic"))
                    val ops = body.getJSONArray("operations")
                    assertEquals(1, ops.length())
                    val sent = ops.getJSONObject(0).getJSONObject("record")
                    assertEquals(item.id, sent.getString("recordName"))
                    assertEquals(record.getString("recordChangeTag"), sent.getString("recordChangeTag"))
                    assertFalse(sent.has("expiryDay") || sent.has("expiryInstant"))
                    val patch = sent.getJSONObject("fields")
                    when (++writes) {
                        1 -> assertEquals(setOf("notes", "updatedAt"), patch.keys().asSequence().toSet())
                        2 -> assertEquals(setOf("expiresOn", "updatedAt"), patch.keys().asSequence().toSet())
                        else -> error("Unexpected repeat upload")
                    }
                    for (field in patch.keys()) fields.put(field, patch.getJSONObject(field))
                    record.put("recordChangeTag", newId())
                    if (writes == 2) throw java.io.IOException("Lost reply")
                    JSONObject().put("records", JSONArray().put(record))
                }
                else -> error("Unexpected request")
            }
        }
        fun gateway() = CloudKitGateway(key, transport)
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(gateway()))
                assertEquals(day, db.items().single { it.id == item.id }.expires)
            }
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.pending())
                val row = db.items().single { it.id == item.id }
                db.save(row.copy(note = "Use first"))
                assertEquals(1, sync.sync(gateway()))
                assertEquals(originalInstant, stamp().getLong("value"))
                assertEquals(day, db.items().single { it.id == item.id }.expires)
                db.save(row.copy(note = "Use first", expires = day.plusDays(1)))
                assertThrows(java.io.IOException::class.java) { sync.sync(gateway()) }
                assertTrue(sync.awaitingReceipt())
                assertEquals("TIMESTAMP", stamp().getString("type"))
                assertEquals(Instant.parse("2030-03-11T19:00:00Z").toEpochMilli(), stamp().getLong("value"))
            }
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(gateway()))
                assertFalse(sync.awaitingReceipt())
                assertEquals(day.plusDays(1), db.items().single { it.id == item.id }.expires)
                stamp().put("value", Instant.parse("2030-03-13T02:15:00Z").toEpochMilli())
                record.put("recordChangeTag", newId())
                assertEquals(0, sync.sync(gateway()))
                val updated = db.items().single { it.id == item.id }
                assertEquals(day.plusDays(3), updated.expires)
                assertEquals("Use first", updated.note)
                assertEquals(0, sync.pending())
                assertEquals(2, writes)
            }
        } finally {
            TimeZone.setDefault(original)
            app.deleteDatabase(key.database)
        }
    }

    @Test fun pausedCookFollowsTheOwnerEditAndRejectsAlreadyCookedMealAfterReopen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val placement = Placement(app.assets)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val stock = Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g")
        val rice = Ingredient("Rice", 100.0, "g")
        val recipe = Recipe(title = "Test rice", servings = 2, ingredients = listOf(rice, Ingredient("Salt")),
            steps = listOf(RecipeStep("Rinse"), RecipeStep("Simmer"), RecipeStep("Serve")))
        val meal = PlannedMeal(recipe.id, LocalDate.now(), servings = 4)
        val timer = CookTimer("Simmer", 600, customStep = 1)
        val pause = CookSession(recipe.id, 2.0, 2, recipe.ingredients.map { it.id }.toSet(),
            showing = false, timers = listOf(timer), mealId = meal.id)
        val updated = recipe.copy(servings = 3, ingredients = listOf(rice), steps = recipe.steps.relocate(1, 2))
        val changed = meal.copy(servings = 9)
        var dish = recipe
        var plan = meal
        val marker = Food(name = TEST_MARKER)
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> JSONObject().put("userRecordName", key.account)
                "shared/changes/zone" -> {
                    val records = listOf(CloudRecords.food(marker), CloudRecords.food(stock),
                        CloudRecords.meal(plan), CloudRecords.recipe(dish))
                    val page = JSONObject().put("zoneID", zone).put("moreComing", false)
                        .put("records", JSONArray(records.map { it.copy(tag = newId()).wire() }))
                    JSONObject().put("zones", JSONArray().put(page))
                }
                else -> error("Unexpected upload or path $path")
            }
        }
        fun pull(db: KitchenStore) = assertEquals(0, CloudSync(db, placement).sync(CloudKitGateway(key, transport)))
        try {
            KitchenStore(app, key).use { db ->
                pull(db)
                db.updateSession(pause)
                dish = updated
                plan = changed
                pull(db)
            }
            KitchenStore(app, key).use { db ->
                val expected = pause.copy(page = 3, gathered = setOf(rice.id), scale = 3.0,
                    timers = listOf(timer.copy(customStep = 2)))
                assertEquals(expected, db.cookSession())
                val preview = db.planner.plan(updated.ingredients, db.items(), expected.scale)
                assertEquals(200.0, preview.deductions.single().remaining, 0.00001)
                plan = plan.copy(cookedAt = System.currentTimeMillis())
                pull(db)
                assertEquals(expected, db.cookSession())
                assertThrows(StalePlan::class.java) { db.applyPlan(updated, expected.scale, preview, true, false, placement) }
                assertEquals(500, db.items().single { it.id == stock.id }.quantity.toInt())
                assertEquals(0, CloudSync(db, placement).pending())
            }
        } finally { app.deleteDatabase(key.database) }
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
                    if (revoked) JSONObject().put("membershipEnded", true).put("zoneID", zone).put("account", key.account)
                    else JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                        .put("records", rows).put("moreComing", false)))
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
        fun sync(db: KitchenStore) = CloudSync(db, placement).sync(CloudKitGateway(key, transport, returningMember = true))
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

    @Test fun offlinePagesKeepConfirmedWorkAndRecoverInterruptedSecondPage() = interruptedPages(plan = false)

    @Test fun longMealPlanKeepsOneRecipeThroughInterruptedSecondPage() = interruptedPages(plan = true)

    private fun interruptedPages(plan: Boolean) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val placement = Placement(app.assets)
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m")
        val rows = linkedMapOf(marker.id to marker)
        val recipe = Recipe(title = "Test risotto", ingredients = listOf(Ingredient("Rice")),
            steps = listOf(RecipeStep("Stir.")))
        val sizes = mutableListOf<Int>()
        val created = mutableSetOf<String>()
        var interrupted = ""
        var callers = 0
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                "public/users/caller" -> {
                    callers++
                    JSONObject().put("userRecordName", key.account)
                }
                "shared/changes/zone" -> {
                    val input = body.getJSONArray("zones").getJSONObject(0)
                    val start = input.optInt("syncToken", 0)
                    val records = rows.values.drop(start).take(input.getInt("resultsLimit"))
                    val page = JSONObject().put("zoneID", zone).put("records", JSONArray(records.map { it.wire() }))
                        .put("syncToken", (start + records.size).toString()).put("moreComing", start + records.size < rows.size)
                    JSONObject().put("zones", JSONArray().put(page))
                }
                "shared/records/modify" -> {
                    assertTrue(body.getBoolean("atomic"))
                    assertEquals(key.owner, body.getJSONObject("zoneID").getString("ownerRecordName"))
                    val ops = body.getJSONArray("operations")
                    sizes.add(ops.length())
                    val reply = JSONArray()
                    for (index in 0 until ops.length()) {
                        val op = ops.getJSONObject(index)
                        val record = CloudRecords.fromWire(op.getJSONObject("record"))
                        val previous = rows[record.id]
                        if (previous == null) {
                            assertEquals("create", op.getString("operationType"))
                            assertTrue(created.add(record.id))
                        } else {
                            assertEquals("update", op.getString("operationType"))
                            assertEquals(previous.tag, record.tag)
                        }
                        val saved = record.copy(tag = newId(), fields = previous?.fields.orEmpty() + record.fields)
                        rows[record.id] = saved
                        reply.put(saved.wire())
                        if (sizes.size == 2) interrupted = record.id
                    }
                    if (plan) {
                        assertEquals(1, rows.values.count { it.type == CloudType.Recipe })
                        val meals = rows.values.filter { it.type == CloudType.PlannedMeal }
                        assertEquals(created.size - 1, meals.size)
                        assertTrue(meals.all { it.string("recipeUUID") == recipe.id })
                    }
                    if (sizes.size == 2) throw java.io.IOException("Simulated lost receipt")
                    JSONObject().put("records", reply)
                }
                else -> error("Unexpected transfer")
            }
        }
        try {
            KitchenStore(app, key).use { db ->
                db.writableDatabase.beginTransaction()
                try {
                    if (plan) {
                        db.saveRecipe(recipe)
                        val day = java.time.LocalDate.now()
                        repeat(400) { db.saveMeal(PlannedMeal(recipe.id, day.plusDays(it.toLong()))) }
                    } else repeat(401) { db.save(Food(name = "Offline $it")) }
                    db.writableDatabase.setTransactionSuccessful()
                } finally { db.writableDatabase.endTransaction() }
                val sync = CloudSync(db, placement)
                assertThrows(java.io.IOException::class.java) { sync.sync(CloudKitGateway(key, transport)) }
                assertEquals(listOf(200, 200), sizes)
                assertEquals(201, sync.pending())
                assertTrue(sync.awaitingReceipt())
                if (plan) db.saveMeal(db.meals().single { it.id == interrupted }.copy(note = "Edited while offline"))
                else db.save(db.items().single { it.id == interrupted }.copy(note = "Edited while offline"))
            }
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, placement)
                assertEquals(2, sync.sync(CloudKitGateway(key, transport)))
                assertEquals(5, callers)
                assertEquals(listOf(200, 200, 2), sizes)
                assertEquals(401, created.size)
                assertEquals("Edited while offline", rows.getValue(interrupted).string(if (plan) "note" else "notes"))
                assertFalse(sync.awaitingReceipt())
                assertEquals(0, sync.pending())
                assertEquals(0, sync.sync(CloudKitGateway(key, transport)))
                if (plan) {
                    assertEquals(recipe, db.recipes().single())
                    assertEquals(400, db.meals().count { it.recipeId == recipe.id })
                    assertEquals("Edited while offline", db.meals().single { it.id == interrupted }.note)
                    assertEquals(marker.id, db.items().single().id)
                } else assertEquals(402, db.items().size)
            }
        } finally {
            app.deleteDatabase(key.database)
        }
    }

    @Test fun personalSnapshotUsesOnlyPrivateReadsAndQueuesTheReviewedPhotoOnce() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val member = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val source = member.personalKey()
        check(!app.getDatabasePath(member.database).exists() && !app.getDatabasePath(source.database).exists())
        val rules = Placement(app.assets)
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff438765.toInt())
        val bytes = PhotoCodec.encode(bitmap)
        bitmap.recycle()
        val digest = photoDigest(bytes)
        val recipe = Recipe(title = "Personal soup", photo = digest)
        val food = Food(name = "Personal kale", photo = digest, note = "Wash leaves")
        val meal = PlannedMeal(recipe.id, java.time.LocalDate.parse("2031-07-03"))
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m")
        val zone = JSONObject().put("zoneName", TEST_ZONE)
        var reads = 0
        var corrupt = true

        fun preview(db: KitchenStore): KitchenTransferReview {
            var page = 0
            val transport = object : CloudTransport {
                override val environment = member.environment
                override fun request(path: String, body: JSONObject): JSONObject = when (path) {
                    "public/users/caller" -> JSONObject().put("userRecordName", member.account)
                    "private/changes/zone" -> {
                        val request = body.getJSONArray("zones").getJSONObject(0)
                        assertEquals(zone.toString(), request.getJSONObject("zoneID").toString())
                        val rows = JSONArray()
                        if (page++ == 0) {
                            assertFalse(request.has("syncToken"))
                            rows.put(marker.wire()).put(CloudRecords.recipe(recipe).copy(tag = "r").wire())
                        } else {
                            assertEquals("next", request.getString("syncToken"))
                            rows.put(CloudRecords.food(food).copy(tag = "f").wire())
                                .put(CloudRecords.meal(meal).copy(tag = "p").wire())
                        }
                        JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                            .put("records", rows).put("syncToken", "next").put("moreComing", page == 1)))
                    }
                    "private/photos/read" -> {
                        assertEquals(2, page)
                        assertEquals(digest, body.getString("digest"))
                        reads++
                        val photo = if (corrupt) byteArrayOf(1, 2) else bytes
                        JSONObject().put("data", Base64.getEncoder().encodeToString(photo))
                    }
                    else -> error("Unexpected private request $path")
                }
            }
            return KitchenTransfer.previewPersonal(CloudKitGateway(source, transport), db, rules)
        }

        try {
            KitchenStore(app, member).use { db ->
                assertEquals("PHOTO_MISMATCH", assertThrows(CloudFailure::class.java) { preview(db) }.code)
                assertTrue(db.recipes().isEmpty())
                corrupt = false
                val review = preview(db)
                assertEquals(3, review.total)
                assertEquals(setOf(digest), review.photos)
                assertNull(db.photos.read(digest))
                assertEquals(0, CloudSync(db, rules).pending())
                KitchenTransfer.confirmPersonal(review, db, rules)
                assertEquals(2, reads)
            }
            KitchenStore(app, member).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(3, sync.pending())
                assertEquals("Personal soup", db.recipes().single().title)
                assertEquals(db.recipes().single().id, db.meals().single().recipeId)
                assertEquals("Wash leaves", db.items().single().note)
                assertArrayEquals(bytes, db.photos.read(digest))
                var uploads = 0
                val shared = object : CloudGateway {
                    override val key = member
                    override fun snapshot() = emptyMap<String, CloudRecord>()
                    override fun uploadPhoto(digest: String, bytes: ByteArray) {
                        uploads++
                        assertEquals(photoDigest(bytes), digest)
                    }
                    override fun commit(operations: List<CloudOperation>) =
                        operations.associate { it.record.id to it.record.copy(tag = "accepted") }
                }
                assertEquals(3, sync.sync(shared))
                assertEquals(1, uploads)
                assertEquals(0, preview(db).total)
                assertEquals(2, reads)
                assertFalse(app.getDatabasePath(source.database).exists())
            }
        } finally {
            app.deleteDatabase(member.database)
        }
    }

    @Test fun restoreSavedOwnerKeepsNewerRowsAndRecoversLinkedPhotoAfterLostReply() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = java.io.File(app.cacheDir, "restore-${newId()}")
        check(folder.mkdir())
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getNoBackupFilesDir() = folder
        }
        val account = newId()
        val owner = HouseholdKey(account, account, TEST_ZONE, false, "development")
        val next = owner.copy(revision = 1)
        val other = newId()
        val foreign = next.copy(account = other, owner = other)
        check(listOf(owner, next, foreign).none { app.getDatabasePath(it.database).exists() })
        val rules = Placement(app.assets)
        val bitmap = Bitmap.createBitmap(236, 206, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff325534.toInt())
        val bytes = PhotoCodec.encode(bitmap)
        bitmap.recycle()
        val digest = photoDigest(bytes)
        val recipe = Recipe(title = "Offline peas", photo = digest)
        val linked = PlannedMeal(recipe.id, java.time.LocalDate.parse("2032-04-09"))
        val food = Food(name = "Mint", photo = digest)
        val old = Food(name = "Keep newer", quantity = 8.toBigDecimal())
        val current = old.copy(quantity = 3.toBigDecimal(), note = "Live note")
        val marker = Food(name = TEST_MARKER)
        val rows = listOf(current, marker).associate { it.id to CloudRecords.food(it).copy(tag = newId()) }.toMutableMap()
        var writes = 0
        var uploads = 0
        val source = object : CloudGateway {
            override val key = owner
            override fun snapshot() = rows.toMap()
            override fun uploadPhoto(digest: String, bytes: ByteArray) {
                assertEquals(recipe.photo, digest)
                assertEquals(digest, photoDigest(bytes))
                uploads++
            }
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(setOf(food.id, recipe.id, linked.id), operations.map { it.record.id }.toSet())
                for (operation in operations) {
                    assertEquals("create", operation.kind)
                    assertNull(rows.put(operation.record.id, operation.record.copy(tag = newId())))
                }
                writes++
                throw CloudFailure("CHANNEL_CLOSED")
            }
        }
        try {
            KitchenStore(context, owner).use { db ->
                db.photos.attach(db.photos.stage(bytes))
                db.save(Food(name = TEST_MARKER))
                db.saveRecipe(recipe)
                db.saveMeal(linked)
                db.save(old)
                db.save(food)
            }
            val selection = KitchenSelection(context)
            val saved = selection.retain(owner)
            val api = selection.bind(source)
            assertEquals(next, api.key)
            KitchenStore(context, saved).use { copy ->
                KitchenStore(context, foreign).use { otherAccount ->
                    assertThrows(IllegalArgumentException::class.java) { KitchenTransfer(copy, otherAccount, rules) }
                    assertFalse(app.getDatabasePath(foreign.database).exists())
                }
                KitchenStore(context, next).use { db ->
                    val sync = CloudSync(db, rules)
                    assertTrue(sync.restorePersonal(api))
                    val transfer = KitchenTransfer(copy, db, rules)
                    val review = transfer.review()
                    assertEquals(saved, review.offline)
                    assertEquals(3, review.total)
                    assertEquals(1, review.skipped)
                    assertEquals(setOf(digest), review.photos)
                    assertEquals(0, sync.pending())
                    assertNull(db.photos.read(digest))
                    transfer.confirm(review)
                    assertEquals(3, sync.pending())
                    assertEquals(0, uploads)
                    assertEquals(0, writes)
                    assertEquals(current, db.items().single { it.id == old.id })
                    assertEquals(marker.id, db.items().single { it.name == TEST_MARKER }.id)
                    assertEquals("CHANNEL_CLOSED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                }
            }
            val reopened = KitchenSelection(context)
            KitchenStore(context, reopened.copies().single()).use { copy ->
                KitchenStore(context, next).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(0, sync.sync(reopened.bind(source)))
                    assertFalse(sync.awaitingReceipt())
                    assertEquals(1, writes)
                    assertEquals(1, uploads)
                    assertEquals(5, rows.size)
                    assertEquals(0, KitchenTransfer(copy, db, rules).review().total)
                    assertEquals(recipe.id, db.meals().single().recipeId)
                    assertEquals(recipe.id, db.recipes().single().id)
                    assertArrayEquals(bytes, db.photos.read(digest))
                    assertArrayEquals(bytes, copy.photos.read(digest))
                    assertEquals(old, copy.items().single { it.id == old.id })
                }
            }
        } finally {
            app.deleteDatabase(owner.database)
            app.deleteDatabase(next.database)
            folder.deleteRecursively()
        }
    }

    @Test fun ownerRemovalLostReceiptReopensOfflineWithLinkedMealAndPhotoInSeparateDatabase() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = java.io.File(app.cacheDir, "removal-${newId()}")
        check(folder.mkdir())
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getNoBackupFilesDir() = folder
        }
        val account = newId()
        val key = HouseholdKey(account, account, TEST_ZONE, false, "development")
        val next = key.copy(revision = 1)
        check(!app.getDatabasePath(key.database).exists() && !app.getDatabasePath(next.database).exists())
        val rules = Placement(app.assets)
        val image = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888)
        image.eraseColor(0xff334567.toInt())
        val bytes = PhotoCodec.encode(image)
        image.recycle()
        val digest = photoDigest(bytes)
        val recipe = Recipe(title = "Stored recipe", photo = digest)
        val meal = PlannedMeal(recipe.id, java.time.LocalDate.parse("2032-05-02"))
        val records = listOf(CloudRecords.food(Food(name = TEST_MARKER)), CloudRecords.recipe(recipe),
            CloudRecords.meal(meal)).map { it.copy(tag = newId()) }
        val selection = KitchenSelection(isolated)
        var sent = 0
        val gateway = object : CloudGateway {
            override val key = key
            override fun snapshot() = records.associateBy { it.id }
            override fun downloadPhoto(digest: String) = bytes
            override fun commit(operations: List<CloudOperation>) = error("Unexpected upload")
            override fun removePersonal() {
                sent++
                assertTrue(selection.current() is OfflineKitchen)
                throw CloudFailure("CHANNEL_CLOSED")
            }
        }
        try {
            // Simulate death after the marker is durable, before Android
            // rewrites the selection. Never touch real widgets or preferences.
            java.io.File(folder, "selected-kitchen").writeText(JSONObject().put("account", account)
                .put("owner", account).put("environment", "development").put("zone", TEST_ZONE)
                .put("shared", false).toString())
            assertEquals(key, selection.current())
            KitchenStore(isolated, key).use { db ->
                val sync = CloudSync(db, rules)
                assertEquals(0, sync.sync(gateway))
                fun blocked(reason: String) {
                    val failure = assertThrows(CloudFailure::class.java) {
                        sync.removePersonal(gateway) { error("Must keep sync active") }
                    }
                    assertEquals(reason, failure.code)
                    assertEquals(0, sent)
                    assertEquals(key, selection.current())
                }
                db.writableDatabase.execSQL("UPDATE photos SET image=? WHERE digest=?",
                    arrayOf<Any>(byteArrayOf(1, 2, 3), digest))
                blocked("PHOTO_MISMATCH")
                db.writableDatabase.delete("photos", "digest=?", arrayOf(digest))
                blocked("PHOTO_UNAVAILABLE")
                db.photos.attach(db.photos.stage(bytes))
                val exception = assertThrows(CloudFailure::class.java) {
                    sync.removePersonal(gateway) { selection.retain(key) }
                }
                assertEquals("REMOVAL_UNCONFIRMED", exception.code)
                assertEquals("OFFLINE_KITCHEN", assertThrows(CloudFailure::class.java) { sync.sync(gateway) }.code)
            }
            val restarted = KitchenSelection(isolated)
            val offline = restarted.current() as OfflineKitchen
            assertEquals(listOf(offline), restarted.copies())
            assertEquals(next, restarted.bind(gateway).key)
            KitchenStore(isolated, next).use { db ->
                assertTrue(db.recipes().isEmpty())
                assertNull(db.photos.read(digest))
                db.save(Food(name = "Fresh"))
            }
            KitchenStore(isolated, offline).use { db ->
                assertNull(db.household)
                assertEquals(recipe.id, db.recipes().single().id)
                assertEquals(recipe.id, db.meals().single().recipeId)
                assertArrayEquals(bytes, db.photos.read(digest))
                db.save(Food(name = "Keep offline"))
            }
            KitchenStore(isolated, offline).use { db ->
                assertEquals(setOf(TEST_MARKER, "Keep offline"), db.items().map { it.name }.toSet())
            }
            assertEquals(1, sent)
        } finally {
            app.deleteDatabase(key.database)
            app.deleteDatabase(next.database)
            folder.deleteRecursively()
        }
    }

    @Test fun newOwnerSetupVerifiesTheMarkerAndRefusesToOverwriteAfterRestart() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val account = newId()
        val key = HouseholdKey(account, account, TEST_ZONE, false, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m")
        val worker = Executors.newSingleThreadExecutor()
        lateinit var browser: TabMessages
        val phone = TabMessages { browser.accept(it) }
        browser = TabMessages { phone.accept(it) }
        val session = TabExchange(CloudSite.Development, null, phone, creating = true)
        val tab = worker.submit {
            try {
                browser.send(JSONObject().put("sequence", 0).put("environment", key.environment)
                    .put("zone", key.zone).put("account", key.account).put("creating", true)
                    .put("shared", false).put("resume", false).put("owner", key.owner))
                val zone = JSONObject().put("zoneName", key.zone)
                for (step in 1..4) {
                    val request = browser.receive(10)
                    val body = request.getJSONObject("body")
                    val path = request.getString("path")
                    assertEquals(step, request.getInt("sequence"))
                    val response = when (step) {
                        2 -> {
                            assertEquals("private/household/create", path)
                            assertEquals(JSONObject().put("zoneID", zone).toString(), body.toString())
                            JSONObject().put("zoneID", zone).put("account", account).put("created", true)
                        }
                        4 -> {
                            assertEquals("private/changes/zone", path)
                            assertFalse(body.has("includePeople"))
                            assertEquals(zone.toString(), body.getJSONArray("zones").getJSONObject(0)
                                .getJSONObject("zoneID").toString())
                            JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                                .put("records", JSONArray().put(marker.wire())).put("moreComing", false)))
                        }
                        else -> {
                            assertEquals("public/users/caller", path)
                            JSONObject().put("userRecordName", account)
                        }
                    }
                    browser.send(JSONObject().put("sequence", step).put("response", response))
                }
                val ack = browser.receive(10)
                assertTrue(ack.getBoolean("done") && ack.getBoolean("success"))
            } catch (failure: Throwable) {
                phone.fail("INVALID_RESPONSE")
                throw failure
            }
        }
        try {
            val api = session.open()
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                sync.createPersonal(api)
                assertEquals(0, sync.pending())
                db.save(Food(name = "Offline test pears"))
            }
            session.finish(true)
            tab.get(12, TimeUnit.SECONDS)
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, rules)
                val error = assertThrows(CloudFailure::class.java) { sync.createPersonal(api) }
                assertEquals("PREVIOUS_KITCHEN", error.code)
                assertEquals(setOf(TEST_MARKER, "Offline test pears"), db.items().map { it.name }.toSet())
                assertEquals(1, sync.pending())
            }
        } finally {
            session.close()
            browser.fail("CANCELLED")
            worker.shutdownNow()
            app.deleteDatabase(key.database)
        }
    }

    @Test fun confirmedExitReopensPersonalThroughFreshReadOnlyTabAndSurvivesRestart() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val member = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val own = member.personalKey()
        check(!app.getDatabasePath(member.database).exists() && !app.getDatabasePath(own.database).exists())
        val rules = Placement(app.assets)
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m")
        val shopping = Food(name = "Personal apricots", shopping = true)
        val rows = JSONArray().put(marker.wire()).put(CloudRecords.food(shopping).copy(tag = "p").wire())
        val worker = Executors.newSingleThreadExecutor()
        lateinit var browser: TabMessages
        val phone = TabMessages { browser.accept(it) }
        browser = TabMessages { phone.accept(it) }
        val session = TabExchange(CloudSite.Development, member, phone, leaving = true)
        val tab = worker.submit {
            try {
                fun greeting(shared: Boolean) {
                    val hello = JSONObject().put("sequence", 0).put("environment", member.environment)
                        .put("zone", member.zone).put("account", member.account)
                        .put("shared", shared).put("resume", shared)
                    if (shared) hello.put("leaving", true).put("reopen", true)
                    else hello.put("personal", true).put("owner", own.owner)
                    browser.send(hello)
                }
                fun next(index: Int, path: String, response: (JSONObject) -> JSONObject) {
                    val request = browser.receive(10)
                    assertEquals(index, request.getInt("sequence"))
                    assertEquals(path, request.getString("path"))
                    browser.send(JSONObject().put("sequence", index)
                        .put("response", response(request.getJSONObject("body"))))
                }
                fun identity() = next(1, "public/users/caller") { JSONObject().put("userRecordName", member.account) }
                greeting(true)
                identity()
                next(2, "shared/household/leave") {
                    val zone = it.getJSONObject("zoneID")
                    assertEquals(member.owner, zone.getString("ownerRecordName"))
                    JSONObject().put("zoneID", zone).put("account", member.account).put("left", true)
                }
                val ack = browser.receive(10)
                assertTrue(ack.getBoolean("success") && ack.getBoolean("done") && ack.getBoolean("reopen"))
                greeting(false)
                identity()
                next(2, "private/changes/zone") {
                    val zone = it.getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                    assertFalse(zone.has("ownerRecordName"))
                    assertFalse(it.has("includePeople"))
                    assertEquals(TEST_ZONE, zone.getString("zoneName"))
                    JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                        .put("records", rows).put("moreComing", false)))
                }
                val done = browser.receive(10)
                assertTrue(done.getBoolean("done") && done.getBoolean("success"))
                assertFalse(done.has("reopen"))
            } catch (failure: Throwable) {
                phone.fail("INVALID_RESPONSE")
                throw failure
            }
        }
        try {
            KitchenStore(app, member).use { db -> CloudSync(db, rules).leave(session.open()) }
            val personal = requireNotNull(session.openPersonalAfterExit())
            assertEquals(own, personal.key)
            KitchenStore(app, own).use { db -> assertTrue(CloudSync(db, rules).restorePersonal(personal)) }
            session.finish(true)
            tab.get(12, TimeUnit.SECONDS)
            KitchenStore(app, own).use { db ->
                assertEquals(shopping.id, db.items().single { it.shopping }.id)
                assertEquals(0, CloudSync(db, rules).pending())
            }
            KitchenStore(app, member).use { db -> assertTrue(db.items().isEmpty()) }
        } finally {
            session.close()
            browser.fail("CANCELLED")
            worker.shutdownNow()
            app.deleteDatabase(member.database)
            app.deleteDatabase(own.database)
        }
    }
}
