package com.georgevina.souschef

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Serve only the four static probe assets to the system browser. No uploads,
 * auth callbacks, filesystem paths, kitchen data or credentials pass through here.
 * Stops after two minutes or when leaving the Household screen. Once loaded,
 * the browser talks directly to Apple.
 */
internal class ProbeServer(private val asset: (String) -> ByteArray) : Closeable {
    private var listener: ServerSocket? = null
    private val files = mapOf(
        "" to ("index.html" to "text/html"),
        "app.mjs" to ("app.mjs" to "text/javascript"),
        "probe.mjs" to ("probe.mjs" to "text/javascript"),
        "style.css" to ("style.css" to "text/css")
    )

    @Synchronized
    fun start(port: Int = 8794): String {
        close()
        val path = "/${UUID.randomUUID()}/"
        val server = ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))
        val host = "localhost:${server.localPort}"
        listener = server
        thread(isDaemon = true, name = "CloudKit test page") {
            server.use {
                val until = System.nanoTime() + 120_000_000_000L
                while (!server.isClosed) {
                    val left = (until - System.nanoTime()) / 1_000_000
                    if (left <= 0) break
                    val client = try {
                        server.soTimeout = left.toInt()
                        server.accept()
                    } catch (_: IOException) { break }
                    try {
                        client.use { serve(it, host, path) }
                    } catch (_: IOException) { /* Browser cancelled a connection. */ }
                }
            }
        }
        return "http://$host$path"
    }

    @Synchronized
    override fun close() {
        listener?.close()
        listener = null
    }

    private fun serve(socket: Socket, host: String, path: String) {
        socket.soTimeout = 1500
        val input = socket.getInputStream().buffered()
        val headers = StringBuilder()
        while (!headers.endsWith("\r\n\r\n")) {
            val byte = input.read()
            if (byte < 0 || headers.length >= 8192) return
            headers.append(byte.toChar())
        }
        val lines = headers.lines()
        val file = files.entries.singleOrNull { lines.first() == "GET $path${it.key} HTTP/1.1" }?.value
        val output = socket.getOutputStream()
        if (file == null || lines.count { it.startsWith("Host:", true) } != 1 ||
            lines.none { it.equals("Host: $host", ignoreCase = true) }) {
            output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val body = asset(file.first)
        val policy = "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'; " +
            "script-src 'self' https://cdn.apple-cloudkit.com; style-src 'self' 'unsafe-inline'; " +
            "connect-src https://api.apple-cloudkit.com; " +
            "img-src data: https://*.apple-cloudkit.com https://*.icloud.com https://*.icloud-content.com"
        val response = listOf(
            "HTTP/1.1 200 OK", "Content-Type: ${file.second}; charset=utf-8",
            "Content-Length: ${body.size}", "Cache-Control: no-store", "Referrer-Policy: no-referrer",
            "X-Content-Type-Options: nosniff", "Content-Security-Policy: $policy", "Connection: close", "", ""
        )
        output.write(response.joinToString("\r\n").toByteArray())
        output.write(body)
    }
}
