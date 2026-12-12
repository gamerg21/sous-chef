package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
import android.graphics.Bitmap
import java.io.IOException
import java.time.YearMonth
import java.time.LocalDateTime
import javax.crypto.KeyGenerator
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
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompanionServerTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val main = ServerHome("main", "Kitchen A", "owner", true)
    private val other = ServerHome("second", "Kitchen B", "member", false)
    private val session = ServerSession(serverAddress("https://kitchen.example.org")!!, "cook@example.org", "A".repeat(43))

    @Test fun confinesSessionToChosenServerAndPrivateFileRoute() {
        assertEquals("https://nas:8443/base/", serverAddress(" nas:8443/base/// ")?.toString())
        assertEquals("https://example.org/", serverAddress("https://example.org/")?.toString())
        assertEquals(BuildConfig.DEBUG, serverAddress("http://127.0.0.1:18064") != null)
        for (bad in listOf("", "http://192.168.0.12", "http://test.example.org", "http://localhost.example.org",
            "ftp://example.org", "https://a@example.org", "https://u:p@example.org", "https://example.org/?secret=test",
            "https://example.org#x", "https://example.org/../other", "https://example.org/%2e%2e",
            "https://example.org\\path", "https:/example.org", "https:///example.org")) assertNull(bad, serverAddress(bad))
        val api = CompanionClient(session)
        for (path in listOf("https://other.example.org/api/files/id", "//other.example.org", "/api/auth",
            "/api/files/../auth", "/api/files/%2f", "/api/files/file?query"))
            assertThrows(IllegalArgumentException::class.java) { api.photo(path) }
        assertFalse(session.toString().contains(session.token))
        assertThrows(IllegalArgumentException::class.java) { ServerKey("../kitchen.db") }
    }

    @Test fun scopedSelectionSurvivesReopenAndKeepsWidgetsAndUndoSeparated() {
        val key = session.key(main)
        assertNotEquals(key, session.key(other))
        assertNotEquals(key, ServerSession(session.base, "another@example.org", session.token).key(main))
        assertNotEquals(key, ServerSession(serverAddress("other.example.org")!!, session.email, session.token).key(main))
        val selection = KitchenSelection(app)
        KitchenStore(app).use { it.save(Food(name = "Home only")) }
        KitchenStore(app, key).use { db ->
            db.save(Food(name = "Test pears", shopping = true))
            selection.select(key)
            assertThrows(IllegalArgumentException::class.java) {
                KitchenStore(app, session.key(other)).use { target ->
                    db.deletions.delete(target) { error("Wrong kitchen") }
                }
            }
        }
        assertEquals(key, KitchenSelection(app).current())
        val text = app.noBackupFilesDir.resolve("selected-kitchen").readText()
        assertFalse(text.contains(session.email) || text.contains(session.token) || text.contains("example.org"))
        val widget = WidgetSnapshot.read(app, selection.current(), LocalDateTime.now(), 3)!!
        assertEquals(key.database, widget.kitchen)
        assertEquals(listOf("Test pears"), widget.shopping)
        selection.select(null)
        KitchenStore(app, selection.current()).use { assertEquals("Home only", it.items().single().name) }
    }

    @Test fun migrationPreservesLocalAndCloudRowsAndDoesNotAttachServer() {
        val cloud = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        for (key in listOf(null, cloud)) {
            val egg = Food(name = "Test eggs")
            KitchenStore(app, key).use { db ->
                db.save(egg)
                db.writableDatabase.execSQL("DROP TABLE server_base")
                db.writableDatabase.execSQL("DROP TABLE server_refresh")
                db.writableDatabase.version = 11
            }
            KitchenStore(app, key).use { db ->
                assertEquals(listOf(egg), db.items())
                assertEquals(13, db.readableDatabase.version)
                assertNull(db.lastServerRefresh())
                assertNull(db.serverHome())
                assertThrows(IllegalArgumentException::class.java) { ServerMirror(Fixture(), main).refresh(db, rules) }
                if (key != null) {
                    assertEquals(1, CloudSync(db, rules).pending())
                    assertThrows(IllegalArgumentException::class.java) {
                        CompanionServer(app).run(ServerCommand.Restore, db, rules) { fail() }
                    }
                }
            }
        }
    }

    private inner class Fixture : ServerReader {
        override val session = this@CompanionServerTest.session
        var allowed = true
        var failLate = false
        var amount = 250
        var date: String? = "2026-12-16"
        var note = "Initial"
        var photo: ByteArray? = null
        val months = mutableSetOf<String>()
        override fun photo(path: String) = requireNotNull(photo)
        override fun homes() = if (allowed) listOf(main, other) else listOf(other)
        override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
            assertEquals(main, home)
            val empty = JSONArray()
            return when (operation) {
                "inventory:list" -> JSONObject().put("items", JSONArray().put(JSONObject()
                    .put("id", "row1").put("locationId", "fridge").put("name", "Milk")
                    .put("quantity", amount).put("unit", "ml").put("notes", note).put("expiresOn", date)
                    .put("photoUrl", photo?.let { "/api/files/fixture" })))
                "recipes:list" -> JSONObject().put("recipes", empty)
                "shoppingList:get" -> JSONObject().put("items", JSONArray().put(JSONObject()
                    .put("id", "row2").put("name", "Rice").put("checked", false)))
                "mealPlan:list" -> JSONObject().put("entries", empty)
                "expiry:list" -> {
                    if (failLate) throw IOException("Test interruption")
                    months.add(requireNotNull(month))
                    JSONObject().put("outcomes", empty)
                }
                else -> error(operation)
            }
        }
    }

    @Test fun fieldChangesMergeWithoutOverwritingOfflineEditsOrResurrectingDeletes() {
        val api = Fixture()
        val mirror = ServerMirror(api, main)
        val key = session.key(main)
        KitchenStore(app, key).use { db ->
            mirror.refresh(db, rules, 100)
            assertEquals(setOf(YearMonth.now().toString(), YearMonth.now().minusMonths(1).toString()), api.months)
            val milk = db.items().single { !it.shopping }
            db.save(milk.copy(note = "On device"))
            db.remove(db.items().single { it.shopping })
        }
        api.amount = 500
        api.note = "Remote note"
        api.date = null
        KitchenStore(app, key).use { db ->
            mirror.refresh(db, rules, 200)
            val milk = db.items().single()
            assertEquals(500, milk.quantity.toInt())
            assertEquals("On device", milk.note)
            assertNull(milk.expires)
            assertEquals(100L, milk.createdAt)
            mirror.refresh(db, rules, 300)
            assertEquals(milk, db.items().single())
            assertEquals(300L, db.lastServerRefresh())
        }
    }

    @Test fun failedReadRevokedMembershipOrFailedWriteKeepsPriorSnapshotAndReceipt() {
        val api = Fixture()
        val mirror = ServerMirror(api, main)
        KitchenStore(app, session.key(other)).use { db ->
            assertThrows(IllegalArgumentException::class.java) { mirror.refresh(db, rules) }
        }
        KitchenStore(app, session.key(main)).use { db ->
            mirror.refresh(db, rules, 100)
            val initial = db.items()
            api.amount = 600
            api.failLate = true
            assertThrows(IOException::class.java) { mirror.refresh(db, rules, 200) }
            api.failLate = false
            api.allowed = false
            assertThrows(ServerIssue::class.java) { mirror.refresh(db, rules, 300) }
            api.allowed = true
            db.writableDatabase.execSQL("""CREATE TRIGGER abort_refresh BEFORE INSERT ON server_refresh
                BEGIN SELECT RAISE(ABORT, 'test'); END""")
            assertThrows(SQLException::class.java) { mirror.refresh(db, rules, 400) }
            assertEquals(initial, db.items())
            assertEquals(100L, db.lastServerRefresh())
            db.writableDatabase.execSQL("DROP TRIGGER abort_refresh")
            mirror.refresh(db, rules, 500)
            assertEquals(600, db.items().single { !it.shopping }.quantity.toInt())
        }
    }

    @Test fun retainsPhotoAcrossReopenAndRejectsCorruptImage() {
        val api = Fixture()
        val mirror = ServerMirror(api, main)
        val bytes = PhotoCodec.encode(Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888))
        api.photo = bytes
        val key = session.key(main)
        KitchenStore(app, key).use { mirror.refresh(it, rules, 20) }
        KitchenStore(app, key).use { db ->
            api.photo = byteArrayOf(1, 2, 3)
            assertThrows(IllegalArgumentException::class.java) { mirror.refresh(db, rules, 30) }
            assertEquals(20L, db.lastServerRefresh())
            assertArrayEquals(bytes, db.photos.read(requireNotNull(db.items().single { !it.shopping }.photo)))
        }
    }

    @Test fun sessionVaultIsIndependentAndWrongKeyFailsClosed() {
        val key = KeyGenerator.getInstance("AES").generateKey()
        val alias = "test-session"
        val vault = ServerVault(EncryptedAccountFile(app, alias) { key })
        vault.save(session)
        assertEquals(session.token, vault.load()?.token)
        val file = app.noBackupFilesDir.resolve(alias)
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains(session.token))
        val inaccessible = ServerVault(EncryptedAccountFile(app, alias) { KeyGenerator.getInstance("AES").generateKey() })
        KitchenStore(app).use { db -> assertTrue(CompanionServer(app, inaccessible).restore(db).damaged) }
        vault.clear()
        assertNull(vault.load())
    }
}
