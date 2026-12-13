package com.georgevina.souschef

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import org.json.JSONObject

// A single foreground exchange, reachable only on the phone's loopback.
// Chrome retains the Apple session. Each POST answers exactly one outstanding
// request and gets the next one as its response. Do not log request bodies.
internal class BrowserExchange private constructor(private val listener: ServerSocket, private val current: HouseholdKey?) :
    HouseholdConnection, CloudTransport {
    override val environment = "development"
    private val nonce = UUID.randomUUID().toString()
    private val port = listener.localPort
    private val origin = "https://localhost:8794"
    private val mode = if (current?.shared == true) "resume" else "native"
    val url = "$origin/#$mode=$port/$nonce"
    private var sequence = 0
    private var finished = false
    @Volatile private var active: Socket? = null
    @Volatile private var cancelled = false

    companion object {
        fun start(current: HouseholdKey? = null): BrowserExchange {
            require(current == null || current.environment == "development" && current.zone == TEST_ZONE)
            return BrowserExchange(ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")), current)
        }
    }

    override fun open(): CloudGateway {
        val hello = receive(240_000)
        val me = hello.getString("account")
        if (current != null && current.shared) {
            cloudCheck(me == current.account && hello.optBoolean("resume"), "ACCOUNT_CHANGED")
            return CloudKitGateway(current, this, returningMember = true)
        }
        val owner = hello.getString("owner")
        val key = HouseholdKey(me, owner, TEST_ZONE, hello.getBoolean("shared"), environment)
        return CloudKitGateway(key, this)
    }

    override fun request(path: String, body: JSONObject): JSONObject {
        send(JSONObject().put("path", path).put("body", body).put("sequence", ++sequence))
        val answer = receive(60_000)
        cloudCheck(answer.getInt("sequence") == sequence)
        if (answer.has("error")) throw CloudFailure(answer.getString("error"))
        return answer.getJSONObject("response")
    }

    private fun receive(timeout: Int): JSONObject {
        val end = System.nanoTime() + timeout * 1_000_000L
        while (!cancelled) {
            val left = (end - System.nanoTime()) / 1_000_000
            if (left <= 0) throw CloudFailure("TIMEOUT")
            listener.soTimeout = left.toInt()
            val socket = try { listener.accept() } catch (e: IOException) {
                if (cancelled) throw CloudFailure("CANCELLED")
                throw e
            }
            active = socket
            var accepted = false
            try {
                socket.soTimeout = minOf(left.toInt(), 5_000)
                val input = socket.getInputStream().buffered()
                val raw = StringBuilder()
                while (!raw.endsWith("\r\n\r\n")) {
                    val next = input.read()
                    if (next < 0 || raw.length >= 8192) break
                    raw.append(next.toChar())
                }
                val headers = raw.lines()
                fun header(name: String) = headers.filter { it.startsWith("$name:", true) }
                    .singleOrNull()?.substringAfter(':')?.trim()
                if (!raw.endsWith("\r\n\r\n") || header("Host") != "127.0.0.1:$port" ||
                    header("Origin") != origin || headers.any { it.startsWith("Transfer-Encoding:", true) }) continue
                if (headers.first() == "OPTIONS /$nonce HTTP/1.1") {
                    send(JSONObject())
                    continue
                }
                if (headers.first() != "POST /$nonce HTTP/1.1" || header("Content-Type") != "application/json") continue
                val length = header("Content-Length")?.toIntOrNull() ?: continue
                if (length !in 2..8_388_608) continue
                val bytes = ByteArray(length)
                java.io.DataInputStream(input).readFully(bytes)
                val value = JSONObject(String(bytes, Charsets.UTF_8))
                if (value.optInt("sequence", -1) != sequence) continue
                accepted = true
                return value
            } finally {
                if (!accepted) {
                    socket.close()
                    active = null
                }
            }
        }
        throw CloudFailure("CANCELLED")
    }

    private fun send(value: JSONObject) {
        val client = active ?: throw CloudFailure("CANCELLED")
        active = null
        val bytes = value.toString().toByteArray()
        client.use {
            val headers = listOf("HTTP/1.1 200 OK", "Content-Type: application/json",
                "Access-Control-Allow-Origin: $origin", "Access-Control-Allow-Methods: POST, OPTIONS",
                "Access-Control-Allow-Headers: Content-Type", "Access-Control-Allow-Private-Network: true",
                "Cache-Control: no-store", "Connection: close", "Content-Length: ${bytes.size}", "", "")
            it.getOutputStream().apply { write(headers.joinToString("\r\n").toByteArray()); write(bytes); flush() }
        }
    }

    override fun finish(success: Boolean) {
        if (!finished && active != null) send(JSONObject().put("done", true).put("success", success))
        finished = true
    }

    override fun close() {
        cancelled = true
        runCatching { listener.close() }
        runCatching { active?.close() }
    }
}
