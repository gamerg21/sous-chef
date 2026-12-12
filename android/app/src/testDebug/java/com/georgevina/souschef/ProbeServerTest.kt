package com.georgevina.souschef

import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class ProbeServerTest {
    @Test fun packagedPageUsesRelativePaths() {
        val page = java.io.File("../../scripts/cloudkit-probe/index.html").readText()
        assertTrue(page.contains("src=\"./app.mjs\""))
        assertTrue(page.contains("href=\"./style.css\""))
    }

    @Test fun servesOnlyScopedStaticFiles() {
        ProbeServer { "served $it".toByteArray() }.use { probe ->
            val url = probe.start(0)
            assertEquals("served index.html", URL(url).readText())
            assertEquals("served app.mjs", URL(url + "app.mjs").readText())
            assertEquals("served probe.mjs", URL(url + "probe.mjs").readText())
            assertEquals("served style.css", URL(url + "style.css").readText())
            listOf("kitchen.db", "app.mjs?token=test", "../probe.mjs", "serve.mjs").forEach {
                assertEquals(404, (URL(url + it).openConnection() as HttpURLConnection).responseCode)
            }
            val post = URL(url).openConnection() as HttpURLConnection
            post.requestMethod = "POST"
            assertEquals(404, post.responseCode)
        }
    }
}
