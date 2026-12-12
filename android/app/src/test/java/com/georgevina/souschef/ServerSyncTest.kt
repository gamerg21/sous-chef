package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerSyncTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val home = ServerHome("kitchen", "Main", "owner", true)
    private val session = ServerSession(serverAddress("https://server.example.org")!!, "member@example.org", "A".repeat(43))
    private val key = session.key(home)

    private inner class Api : ServerWriter {
        override val session = this@ServerSyncTest.session
        var quantity = 500
        var unit = "g"
        var hide = false
        var removed = false
        var supportsSync = true
        var calls = 0
        val batches = mutableListOf<JSONObject>()
        var answer: (JSONObject) -> JSONObject = { error("Unexpected commit") }
        override fun homes() = listOf(home)
        override fun upload(bytes: ByteArray): String = error("Unexpected image")
        override fun photo(path: String): ByteArray = error("Unexpected download")
        override fun absent(home: ServerHome, records: JSONArray) = if (removed) setOf("stock") else emptySet()
        override fun commit(batch: JSONObject): JSONObject {
            batches.add(batch)
            return answer(batch)
        }
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            calls++
            val result = JSONObject()
            return when (operation) {
                "companion:capabilities" -> result.put("version", if (supportsSync) 1 else 0)
                "inventory:list" -> result.put("items", JSONArray().apply {
                    if (!hide) put(JSONObject().put("id", "stock").put("name", "Oats").put("unit", unit)
                        .put("locationId", "pantry").put("quantity", quantity).put("notes", "From server"))
                })
                "recipes:list" -> result.put("recipes", JSONArray())
                "shoppingList:get" -> result.put("items", JSONArray())
                "mealPlan:list" -> result.put("entries", JSONArray())
                "expiry:list" -> result.put("outcomes", JSONArray())
                else -> error(operation)
            }
        }
    }

    private fun reply(input: JSONObject, applied: Boolean = true): JSONObject {
        val result = JSONArray()
        if (applied) {
            val op = input.getJSONArray("changes").getJSONObject(0)
            result.put(JSONObject().put("localId", op.getString("localId")).put("id", "stock").put("merged", false))
        }
        return JSONObject().put("householdId", home.id).put("sequence", input.getLong("sequence"))
            .put("device", input.getString("device")).put("applied", applied).put("results", result)
    }

    @Test fun refreshKeepsOriginalDeltaAndExplicitClearsAfterVersionTwelveMigration() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(note = "", quantity = 375.toBigDecimal()))
            db.writableDatabase.execSQL("DROP TABLE server_sent")
            db.writableDatabase.execSQL("DROP TABLE server_writes")
            db.writableDatabase.version = 12
        }
        KitchenStore(app, key).use { db ->
            api.quantity = 450
            sync.run(db, rules, false)
            assertEquals(375, db.items().single().quantity.toInt())
            api.answer = { batch ->
                val op = batch.getJSONArray("changes").getJSONObject(0)
                val fields = op.getJSONObject("fields")
                assertEquals(-125, fields.getInt("quantityDelta"))
                assertEquals("g", op.getString("expectedUnit"))
                assertTrue(fields.has("notes") && fields.isNull("notes"))
                assertEquals(2, fields.length())
                api.quantity = 325
                reply(batch)
            }
            sync.run(db, rules, true)
            assertEquals(325, db.items().single().quantity.toInt())
            sync.run(db, rules, true)
            assertEquals(1, api.batches.size)
        }
    }

    @Test fun interruptedRequestSettlesBeforeRefreshAndNeverUploadsLaterEditsWithoutConsent() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(quantity = 400.toBigDecimal()))
            api.answer = { throw IOException("lost request") }
            assertThrows(IOException::class.java) { sync.run(db, rules, true) }
            assertThrows(IllegalStateException::class.java) { ServerMirror(api, home).refresh(db, rules) }
            db.save(db.items().single().copy(quantity = 375.toBigDecimal()))
        }
        KitchenStore(app, key).use { db ->
            api.answer = { reply(it).put("device", newId()) }
            assertThrows(IllegalArgumentException::class.java) { sync.run(db, rules, false) }
            assertNotNull(db.readableDatabase.serverPending())
            api.answer = {
                assertTrue(it.getBoolean("settle"))
                assertEquals(api.batches.first().getJSONArray("changes").toString(), it.getJSONArray("changes").toString())
                reply(it, false)
            }
            sync.run(db, rules, false)
            assertEquals(3, api.batches.size)
            assertNull(db.readableDatabase.serverPending())
            assertEquals(375, db.items().single().quantity.toInt())
            api.answer = {
                assertEquals(2, it.getInt("sequence"))
                assertEquals(-125, it.getJSONArray("changes").getJSONObject(0).getJSONObject("fields").getInt("quantityDelta"))
                api.quantity = 375
                reply(it)
            }
            sync.run(db, rules, true)
            assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
        }
    }

    @Test fun noUploadFromDifferentHouseholdsOrToLegacyServers() {
        val api = Api()
        val sync = ServerSync(api, home)
        for (source in listOf(null, session.key(home.copy(id = "other")))) KitchenStore(app, source).use { db ->
            assertThrows(IllegalArgumentException::class.java) { sync.run(db, rules, true) }
        }
        assertEquals(0, api.calls)
        KitchenStore(app, key).use { db ->
            api.supportsSync = false
            db.save(Food(name = "Offline"))
            assertThrows(ServerIssue::class.java) { sync.run(db, rules, true) }
            assertNull(db.readableDatabase.serverPending())
            sync.run(db, rules, false)
            assertEquals(2, db.items().size)
            assertTrue(api.batches.isEmpty())
        }
    }

    @Test fun incompleteListsAndRefreshCannotEraseOfflineRecords() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            api.hide = true
            sync.run(db, rules, true)
            assertEquals(1, db.items().size)
            api.removed = true
            sync.run(db, rules, false)
            assertEquals(1, db.items().size)
            sync.run(db, rules, true)
            assertTrue(db.items().isEmpty())
            assertTrue(db.serverBase().isEmpty())
        }
    }

    @Test fun localEditsDuringTransferKeepTheirOwnDeltaAndReceiveOtherFields() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            val oats = db.items().single()
            db.save(oats.copy(quantity = 450.toBigDecimal()))
            api.answer = { batch ->
                // Another member also used 50g. A local edit races the reply.
                api.quantity = 400
                db.save(oats.copy(quantity = 425.toBigDecimal()))
                reply(batch)
            }
            sync.run(db, rules, true)
            assertEquals(425, db.items().single().quantity.toInt())
            api.answer = { batch ->
                val patch = batch.getJSONArray("changes").getJSONObject(0).getJSONObject("fields")
                assertEquals(-25, patch.getInt("quantityDelta"))
                api.quantity = 375
                reply(batch)
            }
            sync.run(db, rules, true)
            assertEquals(375, db.items().single().quantity.toInt())
            val publish = ServerMirror(api, home).stage(db, rules, prune = true)
            db.save(db.items().single().copy(note = "During download"))
            publish()
            assertEquals("During download", db.items().single().note)
        }
    }

    @Test fun deferringPublishWithAnOpenEditorPreservesReceiptAndOfflineData() {
        val api = Api()
        val sync = ServerSync(api, home)
        KitchenStore(app, key).use { db ->
            sync.run(db, rules, false)
            db.save(db.items().single().copy(quantity = 450.toBigDecimal()))
            api.answer = { api.quantity = 450; reply(it) }
            assertThrows(ServerDeferred::class.java) {
                kotlinx.coroutines.runBlocking {
                    sync.exchange(db, rules, true) { throw ServerDeferred() }
                }
            }
            assertNotNull(db.readableDatabase.serverPending())
            assertEquals(500, db.serverBase().values.single().row.number("quantity")!!.toInt())
            api.answer = { assertTrue(it.getBoolean("settle")); reply(it) }
            sync.run(db, rules, true)
            assertNull(db.readableDatabase.serverPending())
            assertEquals(2, api.batches.size)
            assertEquals(450, db.items().single().quantity.toInt())
        }
    }

    @Test fun sendsAbsoluteQuantityForNewUnitAndNoDeviceOnlyFields() {
        val oats = Food(name = "Oats", quantity = 500.toBigDecimal(), unit = "g", brand = "Store",
            expires = LocalDate.now(), barcode = "123", photo = "a".repeat(64))
        val base = mapOf(oats.id to ServerBase("stock", CloudRecords.food(oats)))
        val edited = oats.copy(unit = "kg", brand = "Other", photo = null, expires = null)
        val change = serverChanges(base, mapOf(edited.id to CloudRecords.food(edited))).single()
        val fields = change.op.getJSONObject("fields")
        assertEquals(500, fields.getInt("quantity"))
        assertEquals("kg", fields.getString("unit"))
        assertFalse(fields.has("brand") || fields.has("quantityDelta"))
        assertTrue(fields.has("photoUrl") && fields.isNull("photoUrl"))
        assertTrue(fields.has("expiresOn") && fields.isNull("expiresOn"))
        assertTrue(serverChanges(base, mapOf(oats.id to CloudRecords.food(oats.copy(brand = "New")))).isEmpty())
    }
}
