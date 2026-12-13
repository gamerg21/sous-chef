package com.georgevina.souschef

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserExchangeTest {
    private val key = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
    private fun post(channel: BrowserExchange, message: JSONObject): JSONObject {
        val target = channel.url.substringAfter('=')
        val port = target.substringBefore('/').toInt()
        val path = target.substringAfter('/')
        val bytes = message.toString().toByteArray()
        java.net.Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            val request = listOf("POST /$path HTTP/1.1", "Host: 127.0.0.1:$port",
                "Origin: https://localhost:8794", "Content-Type: application/json",
                "Content-Length: ${bytes.size}", "", "").joinToString("\r\n")
            socket.getOutputStream().apply { write(request.toByteArray()); write(bytes); flush() }
            val result = socket.getInputStream().bufferedReader().readText()
            assertTrue(result.startsWith("HTTP/1.1 200"))
            return JSONObject(result.substringAfter("\r\n\r\n"))
        }
    }

    @Test fun returningGuestMustMatchBeforeFetchingTheSavedZone() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            BrowserExchange.start(key).use { channel ->
                assertTrue(channel.url.contains("#resume="))
                val exchange = executor.submit<String> {
                    try {
                        channel.open().snapshot()
                        "unexpected success"
                    } catch (e: CloudFailure) {
                        channel.finish(false)
                        e.code
                    }
                }
                val hello = JSONObject().put("sequence", 0).put("account", "guest").put("resume", true)
                val first = post(channel, hello)
                assertEquals("public/users/caller", first.getString("path"))
                val second = post(channel, JSONObject().put("sequence", 1)
                    .put("response", JSONObject().put("userRecordName", "guest")))
                assertEquals("shared/changes/zone", second.getString("path"))
                val zone = second.getJSONObject("body").getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                assertEquals("owner", zone.getString("ownerRecordName"))
                assertEquals(TEST_ZONE, zone.getString("zoneName"))
                val result = post(channel, JSONObject().put("sequence", 2).put("error", "ZONE_NOT_FOUND"))
                assertFalse(result.getBoolean("success"))
                assertEquals("ACCESS_UNCONFIRMED", exchange.get(5, TimeUnit.SECONDS))
            }
            BrowserExchange.start(key).use { channel ->
                val exchange = executor.submit<String> {
                    try {
                        channel.open()
                        "unexpected success"
                    } catch (e: CloudFailure) {
                        channel.finish(false)
                        e.code
                    }
                }
                val hello = JSONObject().put("sequence", 0).put("account", "someone else").put("resume", true)
                val end = post(channel, hello)
                assertTrue(end.getBoolean("done"))
                assertFalse(end.getBoolean("success"))
                assertEquals("ACCOUNT_CHANGED", exchange.get(5, TimeUnit.SECONDS))
            }
        } finally { executor.shutdownNow() }
    }

    @Test fun usbRemovalUsesScopedReceiptAndRechecksTheAccount() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            BrowserExchange.start(key).use { channel ->
                val exchange = executor.submit<HouseholdKey> {
                    val error = assertThrows(SharedZoneRemoved::class.java) { channel.open().snapshot() }
                    channel.finish(true)
                    error.household
                }
                val hello = JSONObject().put("sequence", 0).put("account", "guest").put("resume", true)
                assertEquals("public/users/caller", post(channel, hello).getString("path"))
                val caller = JSONObject().put("userRecordName", "guest")
                val second = post(channel, JSONObject().put("sequence", 1).put("response", caller))
                val zone = second.getJSONObject("body").getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                val receipt = JSONObject().put("membershipEnded", true).put("account", "guest").put("zoneID", zone)
                val third = post(channel, JSONObject().put("sequence", 2).put("response", receipt))
                assertEquals("public/users/caller", third.getString("path"))
                val end = post(channel, JSONObject().put("sequence", 3).put("response", caller))
                assertTrue(end.getBoolean("success"))
                assertEquals(key, exchange.get(5, TimeUnit.SECONDS))
            }
        } finally { executor.shutdownNow() }
    }

    @Test fun productionHouseholdsCannotConnectToTheDebugExchange() {
        assertThrows(IllegalArgumentException::class.java) {
            BrowserExchange.start(key.copy(environment = "production", zone = "Kitchen"))
        }
    }
}
