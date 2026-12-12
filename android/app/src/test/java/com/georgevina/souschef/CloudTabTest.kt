package com.georgevina.souschef

import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudTabTest {
    private val dev = CloudSite.Development
    private val prod = CloudSite.Production
    private val guest = HouseholdKey("me", "owner", TEST_ZONE, true, "development")

    private fun expect(reason: String, block: () -> Unit) {
        assertEquals(reason, assertThrows(CloudFailure::class.java) { block() }.code)
    }

    private fun frame(sequence: Int, value: JSONObject): String =
        "sc1:$sequence:0:1:" + Base64.getEncoder().encodeToString(value.toString().toByteArray())

    private fun hello(site: CloudSite = dev, shared: Boolean = true, resume: Boolean = false) =
        JSONObject().put("sequence", 0).put("account", "me").put("environment", site.environment)
            .put("zone", site.zone).put("shared", shared).put("resume", resume)
            .apply { if (!resume) put("owner", if (shared) "owner" else "me") }

    @Test fun largeMessagesInBothDirectionsRespectFrameSizeAndSequence() {
        lateinit var tab: TabMessages
        var frames = 0
        val phone = TabMessages {
            check(it.length < 33000)
            frames++
            tab.accept(it)
        }
        tab = TabMessages { phone.accept(it) }
        val payload = "🥗芋éSoup".repeat(125000)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val remote = executor.submit {
                repeat(2) {
                    val received = tab.receive(3)
                    assertEquals(it, received.getInt("sequence"))
                    assertEquals(payload, received.getString("text"))
                    tab.send(received)
                }
            }
            repeat(2) {
                phone.send(JSONObject().put("text", payload).put("sequence", it))
                assertEquals(payload, phone.receive(3).getString("text"))
            }
            remote.get(3, TimeUnit.SECONDS)
            assertTrue(frames > 100)
        } finally {
            phone.fail("CANCELLED")
            tab.fail("CANCELLED")
            executor.shutdownNow()
        }
    }

    @Test fun rejectsInvalidAcknowledgementsSequencesAndQueueOverflow() {
        lateinit var phone: TabMessages
        phone = TabMessages { phone.accept("ok:1:0") }
        expect("INVALID_FRAME") { phone.send(JSONObject().put("data", "a".repeat(25000))) }
        for (bad in listOf("sc1:1:0:1:e30=", "sc1:0:2:1:e30=", "sc1:0:0:0:e30=", "sc1:0:0:1:!!!!")) {
            val channel = TabMessages {}
            channel.accept(bad)
            expect("INVALID_FRAME") { channel.receive(0) }
        }
        val queue = TabMessages {}
        expect("TIMEOUT") { queue.receive(0) }
        repeat(3) { queue.accept(frame(0, hello())) }
        expect("INVALID_FRAME") { queue.receive(0) }
        val cancelled = TabMessages {}
        cancelled.fail("CANCELLED")
        expect("CANCELLED") { cancelled.receive(0) }
        expect("CANCELLED") { cancelled.send(hello()) }
    }

    @Test fun refusesCrossEnvironmentWrongIdentityAndSubstitutedOwnerBeforeAnyRequest() {
        val messages = TabMessages { fail("Household request leaked") }
        assertThrows(IllegalArgumentException::class.java) { TabExchange(prod, guest, messages) }
        fun reject(value: JSONObject, reason: String = "WRONG_HOUSEHOLD") {
            val input = TabMessages { fail("Unexpected request") }
            input.accept(frame(0, value))
            expect(reason) { TabExchange(dev, guest, input).open() }
        }
        reject(hello(prod))
        reject(hello().put("zone", "Kitchen"))
        reject(hello().put("account", "other"), "ACCOUNT_CHANGED")
        reject(hello(resume = true).put("owner", "other"))
        reject(hello(shared = false))
        reject(hello().put("sequence", 1), "INVALID_FRAME")
        reject(JSONObject().put("sequence", 0).put("error", "CANCELLED"), "CANCELLED")
    }

    @Test fun ownerAndGuestSnapshotsUseExpectedZoneAndDevelopmentRequiresMarker() {
        for (site in CloudSite.entries) for (shared in listOf(true, false)) for (resume in listOf(true, false)) {
            val key = HouseholdKey("me", if (shared) "owner" else "me", site.zone, shared, site.environment)
            val scope = if (shared) "shared" else "private"
            lateinit var input: TabMessages
            var finished = false
            val paths = mutableListOf<String>()
            input = TabMessages { frame ->
                val command = JSONObject(String(Base64.getDecoder().decode(frame.substringAfterLast(':'))))
                if (command.optBoolean("done")) finished = true
                else {
                    val index = command.getInt("sequence")
                    paths += command.getString("path")
                    val response = if (index == 1) JSONObject().put("userRecordName", "me")
                    else {
                        val id = command.getJSONObject("body").getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                        assertEquals(site.zone, id.getString("zoneName"))
                        if (shared) assertEquals(key.owner, id.getString("ownerRecordName"))
                        else assertFalse(id.has("ownerRecordName"))
                        JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", id)
                            .put("records", JSONArray()).put("moreComing", false)))
                    }
                    input.accept(frame(index, JSONObject().put("sequence", index).put("response", response)))
                }
            }
            val exchange = TabExchange(site, if (resume) key else null, input)
            val start = JSONObject(exchange.startMessage())
            assertEquals(if (!resume) "connect" else if (shared) "guest" else "owner", start.getString("mode"))
            assertFalse(start.has("account"))
            input.accept(frame(0, hello(site, shared, resume && shared)))
            val gateway = exchange.open()
            assertEquals(key, gateway.key)
            if (site == dev) expect("TEST_MARKER_REQUIRED") { gateway.snapshot() }
            else assertTrue(gateway.snapshot().isEmpty())
            assertEquals(listOf("public/users/caller", "$scope/changes/zone"), paths)
            exchange.finish(site == prod)
            exchange.close()
            assertTrue(finished)
        }
    }
}
