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
class CloudSyncTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val placement by lazy { Placement(app.assets) }
    private val key = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
    private val date = LocalDate.parse("2030-01-01")
    private val food = Food(name = "Milk", unit = "L", quantity = 10.toBigDecimal(), expires = date,
        brand = "Farm", category = "Dairy", barcode = "001234", place = Place.Fridge)
    private val recipe = Recipe(title = "Bread", servings = 2, tags = listOf("Baking", "Bread"),
        ingredients = listOf(Ingredient("flour", 1.5, "cups", "sifted", "AP flour"), Ingredient("Salt")),
        steps = listOf(RecipeStep("Mix")), favorited = true, proteinGrams = 3.5)
    private val remote = Server(key)

    private class Server(override val key: HouseholdKey) : CloudGateway {
        val rows = mutableMapOf<String, CloudRecord>()
        var requests = 0
        var interrupted = false
        fun set(row: CloudRecord) { rows[row.id] = row.copy(tag = newId()) }
        override fun snapshot() = rows.toMap()
        override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
            requests++
            for (op in operations) {
                assertEquals(rows[op.record.id]?.tag, op.record.tag)
                if (op.kind == "delete") rows.remove(op.record.id) else set(op.record)
            }
            if (interrupted) throw IOException("Lost acknowledgement")
            return rows.toMap()
        }
    }

    @Test fun everyRecordRoundTripsWithoutEchoOrOverwritingUnmodelledFields() {
        val rows = listOf(CloudRecords.food(food), CloudRecords.food(food.asPurchase().copy(unspecified = true)),
            CloudRecords.recipe(recipe), CloudRecords.meal(PlannedMeal(recipe.id, date, MealSlot.Lunch, 3)),
            CloudRecords.outcome(PantryOutcome("Apple", false, date, date)))
        for (row in rows) {
            val wire = row.wire()
            wire.getJSONObject("fields").put("serverID", JSONObject().put("value", "server"))
                .put("photo", JSONObject().put("value", JSONObject().put("downloadURL", "private")))
            val projected = CloudRecords.canonical(CloudRecords.fromWire(wire))
            assertEquals(row, projected)
            remote.set(projected)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, sync.pending())
            assertEquals(recipe, db.recipes().single())
            assertEquals(food.barcode, db.items().single { !it.shopping }.barcode)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, remote.requests)
            val patch = CloudMerge.changes(remote.rows, remote.rows + (recipe.id to CloudRecords.recipe(recipe.copy(favorited = false))))
                .single().wire(100)
            val changed = patch.getJSONObject("record").getJSONObject("fields")
            assertEquals(setOf("favorited"), changed.keys().asSequence().toSet())
            assertEquals(0, changed.getJSONObject("favorited").getInt("value"))
        }
    }

    @Test fun wrongHouseholdNeverReceivesLocalKitchenOrAnotherAccountsPendingChanges() {
        KitchenStore(app).use { db ->
            db.save(food)
            assertThrows(IllegalArgumentException::class.java) { CloudSync(db, placement) }
        }
        KitchenStore(app, key).use { db ->
            assertTrue(db.items().isEmpty())
            db.save(food.asPurchase())
            val sync = CloudSync(db, placement)
            for (other in listOf(key.copy(account = "guest2"), key.copy(owner = "newOwner"),
                key.copy(zone = "Kitchen"), key.copy(zone = "Kitchen", environment = "production"))) {
                val otherServer = Server(other)
                assertThrows(CloudFailure::class.java) { sync.sync(otherServer) }
                assertEquals(0, otherServer.requests)
                KitchenStore(app, other).use { assertTrue(it.items().isEmpty()) }
            }
            assertEquals(1, sync.pending())
        }
        KitchenStore(app).use { assertEquals(food, it.items().single()) }
    }

    @Test fun mergeOfflineStockDeltaOnceOverAnIndependentEditAndLostReply() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
        }
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal(), note = "Open")))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(1, sync.pending())
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
        }
        remote.interrupted = false
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals("5 L", db.items().single().amount)
            assertEquals("Open", db.items().single().note)
            assertEquals(1, remote.requests)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun puttingAwayChangesRecordIdentityAndRemoteDeleteStopsQueuedEdits() {
        val purchase = food.asPurchase().copy(checked = true)
        remote.set(CloudRecords.food(purchase))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            assertEquals(2, sync.sync(remote))
            assertFalse(purchase.id in remote.rows)
            assertEquals(CloudType.PantryItem, remote.rows.values.single().type)
            db.save(db.items().single().copy(note = "Locally edited"))
            remote.rows.clear()
            assertEquals(0, sync.sync(remote))
            assertTrue(db.items().isEmpty())
        }
    }

    @Test fun lostCreateReplyAndOwnerCheckOffSurviveAnotherLocalEdit() {
        val line = Food(name = "Pear", shopping = true)
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            db.save(line)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.food(line.copy(checked = true)))
            db.save(line.copy(note = "Green"))
            remote.interrupted = false
            assertEquals(1, sync.sync(remote))
            val result = remote.rows.values.single()
            assertEquals("Green", result.fields["note"])
            assertEquals(1L, result.fields["checked"])
            assertEquals(0, sync.pending())
        }
    }

    @Test fun recipeDataFromSwiftWithDifferentKeyOrderDoesNotCreateAnEdit() {
        val row = CloudRecords.recipe(recipe).wire()
        val bytes = row.getJSONObject("fields").getJSONObject("ingredientsJSON")
        val decoded = JSONArray(String(java.util.Base64.getDecoder().decode(bytes.getString("value"))))
        val obj = decoded.getJSONObject(0)
        obj.put("id", obj.remove("id"))
        bytes.put("value", java.util.Base64.getEncoder().encodeToString(decoded.toString().toByteArray()))
        assertEquals(recipe, CloudRecords.toRecipe(CloudRecords.fromWire(row)))
        assertEquals(CloudRecords.recipe(recipe), CloudRecords.canonical(CloudRecords.fromWire(row)))
    }

    @Test fun partialOrMisroutedSnapshotsDoNotDropData() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val responses = object : CloudTransport {
                override val environment = "development"
                var wrongZone = false
                var account = "guest"
                override fun request(path: String, body: JSONObject): JSONObject {
                    if (path == "public/users/caller") return JSONObject().put("userRecordName", account)
                    assertEquals("shared/changes/zone", path)
                    val id = JSONObject().put("zoneName", TEST_ZONE).put("ownerRecordName", if (wrongZone) "someone" else "owner")
                    val page = JSONObject().put("zoneID", id).put("records", JSONArray()).put("moreComing", true)
                        .put("syncToken", "repeated")
                    return JSONObject().put("zones", JSONArray().put(page))
                }
            }
            val api = CloudKitGateway(key, responses)
            fun fails(code: String) {
                assertEquals(code, assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                assertEquals(food.id, db.items().single().id)
                assertEquals(0, sync.pending())
            }
            fails("INCOMPLETE_SNAPSHOT")
            responses.wrongZone = true
            fails("UNEXPECTED_ZONE")
            responses.account = "new guest"
            fails("ACCOUNT_CHANGED")
        }
    }
}
