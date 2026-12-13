package com.georgevina.souschef

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal class CommunityProblem(val reason: String, val needsConnection: Boolean = false) : IOException(reason)
internal class ConnectionExpired : IOException()
internal class CommunityReply(val status: Int, val data: JSONObject)

internal fun interface CommunityTransport {
    fun send(request: Request): CommunityReply
}

// No cookies, redirects, logging interceptor or retries of submitted writes.
// Only the paired .cloud endpoint receives password credentials.
internal object CommunityHttp : CommunityTransport {
    private val client by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(RecipeWeb.publicDns)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(25, TimeUnit.SECONDS).build()
    }

    override fun send(request: Request): CommunityReply = client.newCall(request).execute().use {
        val body = it.body
        val data = if (it.isSuccessful && body != null) {
            val limit = if (request.method == "GET") 12_000_000 else 2_000_000
            JSONObject(RecipeWeb.read(body.byteStream(), limit, false).toString(Charsets.UTF_8))
        } else JSONObject()
        CommunityReply(it.code, data)
    }
}

internal fun accountHost(origin: String): HttpUrl? {
    if (!Regex("https://[a-z0-9][a-z0-9-]*\\.convex\\.site").matches(origin)) return null
    return RecipeWeb.link(origin.removeSuffix(".site") + ".cloud")
}

internal fun String.characters() = codePointCount(0, length)
internal fun validCommunityEmail(email: String) =
    email.length <= 320 && Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(email.trim())

internal class CommunityConnection(val origin: String, val token: String, val profile: PublicCook,
                                   val moderator: Boolean) {
    init {
        require(accountHost(origin) != null && token.matches(Regex("[a-f0-9]{64}")))
    }
}

internal class CommunityAccess(val origin: String, private val transport: CommunityTransport = CommunityHttp) {
    private val service = requireNotNull(RecipeWeb.link(origin)).also { require(communityOrigin(origin) == origin) }
    private val auth = accountHost(origin)

    private fun request(url: HttpUrl, body: JSONObject?, token: String? = null): CommunityReply {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
            .header("Cache-Control", "no-store")
        if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
        if (token != null) builder.header("Authorization", "Bearer $token")
        return transport.send(builder.build())
    }

    fun report(body: JSONObject, connection: CommunityConnection? = null): ReportOutcome {
        require(connection == null || (auth != null && connection.origin == origin))
        val reply = request(service.newBuilder().addPathSegments("api/v2/report").build(), body, connection?.token)
        return reportResult(reply, connection != null)
    }

    fun recordSave(id: String, clientKey: String): Int {
        require(clientKey.matches(Regex("[a-f0-9]{64}")) && id.matches(Regex("[a-zA-Z0-9_-]{1,256}")))
        val url = service.newBuilder().addPathSegments("api/v2/save").build()
        val reply = request(url, JSONObject().put("id", id).put("clientKey", clientKey))
        if (reply.status !in 200..299) throw IOException()
        return reply.data.getInt("saveCount").also { require(it > 0) }
    }

    private fun action(path: String, arguments: JSONObject, token: String? = null): Any? {
        val host = auth ?: throw CommunityProblem("Account access requires a matching Community service.")
        val envelope = JSONObject().put("path", path).put("format", "convex_encoded_json")
            .put("args", JSONArray().put(arguments))
        val reply = request(host.newBuilder().addPathSegments("api/action").build(), envelope, token)
        if (reply.status == 429) throw CommunityProblem("Too many attempts. Try again later.")
        if (reply.status !in 200..299 || reply.data.optString("status") != "success") {
            throw CommunityProblem(when (path) {
                "hub:issueToken" -> "Couldn’t connect this device. Check the account’s connection limit on the web."
                else -> "Couldn’t sign in. Check the email, password and Community address."
            })
        }
        return reply.data.opt("value")
    }

    private fun password(params: JSONObject): JSONObject {
        val args = JSONObject().put("provider", "password").put("params", params)
        return action("auth:signIn", args) as? JSONObject ?: throw CommunityProblem("Sign-in didn’t finish.")
    }

    fun reset(email: String) {
        require(validCommunityEmail(email))
        val address = email.trim().lowercase()
        val target = requireNotNull(auth).newBuilder().addPathSegments("community-account/recovery")
            .addQueryParameter("email", address).build()
        try {
            val result = password(JSONObject().put("flow", "reset").put("email", address)
                .put("redirectTo", target.encodedPath + "?" + target.encodedQuery))
            require(result.optBoolean("started"))
        } catch (_: CommunityProblem) {
            throw CommunityProblem("Couldn’t request a reset link. Check your email address or contact the community operator.")
        }
    }

    fun login(email: String, password: String, newName: String?): CommunityConnection {
        require(validCommunityEmail(email) && password.length in 8..128)
        val params = JSONObject().put("email", email.trim().lowercase()).put("password", password)
            .put("flow", if (newName == null) "signIn" else "signUp")
        if (newName != null) {
            require(newName.trim().characters() in 1..40)
            params.put("name", newName.trim())
        }
        val login = password(params).optJSONObject("tokens")?.required("token", 16384)
            ?: throw CommunityProblem("Sign-in didn’t finish. Try again.")
        val publisher = try {
            val result = action("hub:issueToken", JSONObject(), login) as? String
            requireNotNull(result).also { require(it.matches(Regex("[a-f0-9]{64}"))) }
        } finally {
            // The short-lived password session is never stored or used for
            // Community API calls. Signing it out leaves the publisher active.
            try { action("auth:signOut", JSONObject(), login) } catch (_: Exception) { /* Discard locally. */ }
        }
        return profile(publisher)
    }

    fun apple(step: String, body: JSONObject): JSONObject {
        require(auth != null && step in setOf("start", "finish"))
        val response = request(service.newBuilder().addPathSegments("api/v1/apple/android/$step").build(), body)
        return when (response.status) {
            200 -> response.data
            404, 405, 501, 503 -> throw CommunityProblem("This Community hasn’t enabled Sign in with Apple for Android.")
            400, 401 -> throw CommunityProblem("Apple sign-in expired or couldn’t be verified. Start again.")
            403 -> throw CommunityProblem("This Community account is suspended.")
            429 -> throw CommunityProblem("Too many sign-in attempts. Try again later.")
            else -> throw CommunityProblem("Apple sign-in is unavailable. Try again later.")
        }
    }

    private fun api(url: HttpUrl, body: JSONObject?, token: String): JSONObject {
        require(auth != null && url.scheme == service.scheme && url.host == service.host &&
            url.port == service.port && url.username.isEmpty() && url.password.isEmpty() &&
            url.encodedPath.startsWith("/api/"))
        val reply = request(url, body, token)
        if (body == null && reply.status in setOf(404, 405, 501)) throw MissingJsonEndpoint()
        return when (reply.status) {
            in 200..299 -> reply.data
            401 -> throw ConnectionExpired()
            400 -> throw CommunityProblem("Check the entry and Community guidelines, then try again.")
            403 -> throw CommunityProblem("This account can’t perform that action.")
            413 -> throw CommunityProblem("Shorten the recipe or share without a photo.")
            429 -> throw CommunityProblem("Too many requests. Try again later.")
            else -> throw IOException()
        }
    }

    fun get(connection: CommunityConnection, url: HttpUrl): JSONObject {
        require(connection.origin == origin)
        return api(url, null, connection.token)
    }

    fun post(connection: CommunityConnection, path: String, body: JSONObject): JSONObject {
        require(connection.origin == origin && path.matches(Regex("v[12]/[a-z]+(/[a-z]+)*")))
        return api(service.newBuilder().addPathSegments("api/$path").build(), body, connection.token)
    }

    fun profile(token: String): CommunityConnection {
        val result = api(service.newBuilder().addPathSegments("api/v2/me").build(), JSONObject(), token)
        return CommunityConnection(origin, token, result.cook(), result.getBoolean("moderator"))
    }

    fun edit(connection: CommunityConnection, name: String, bio: String): CommunityConnection {
        require(name.trim().characters() in 1..40 && bio.trim().characters() <= 160)
        val result = post(connection, "v2/me/profile", JSONObject().apply {
            if (name.trim() != connection.profile.name) put("name", name.trim())
            if (bio.trim() != connection.profile.bio) put("bio", bio.trim())
        })
        return CommunityConnection(origin, connection.token, result.cook(), result.getBoolean("moderator"))
    }
}
