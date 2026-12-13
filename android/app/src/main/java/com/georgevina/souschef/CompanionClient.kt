package com.georgevina.souschef

import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal class ServerIssue(val explanation: String, val unknownOperation: Boolean = false) : IOException(explanation)
internal class ServerSessionEnded : IOException()
internal data class ServerHome(val id: String, val name: String, val role: String, val current: Boolean)

internal fun serverAddress(address: String): HttpUrl? {
    val text = address.trim().trimEnd('/')
    if (text.isEmpty() || text.length > 2048 ||
        text.any { it.isWhitespace() || it.isISOControl() || it in "@\\?#%" }) return null
    if (Regex("""^(https?):(?!//)""", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
    val raw = if ("://" in text) text else "https://$text"
    if (raw.substringAfter("://").startsWith('/') || raw.substringAfter("://").contains("://") || raw.split('/').any { it == ".." || it == "." }) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (!url.isHttps && !homeHost(url.host)) return null
    return url.newBuilder().addPathSegment("").build()
}

// Deliberately not a data class. Never include a session cookie in a UI
// state, saved-state Bundle, log message or database filename.
internal class ServerSession(val base: HttpUrl, val email: String, val token: String,
                             val automatic: Set<String> = emptySet(), val confirmedHttp: String? = null,
                             val background: Set<String> = emptySet()) {
    init {
        require(serverAddress(base.toString()) == base)
        require(confirmedHttp == if (base.isHttps) null else base.toString())
        require(token.matches(Regex("[a-zA-Z0-9_-]{43}")))
        require(validCommunityEmail(email))
        require(automatic.size <= 500)
        automatic.forEach { ServerKey(it) }
        require(background.isEmpty() || base.isHttps && automatic.containsAll(background))
    }

    fun key(home: ServerHome) = serverKey(base.toString(), email, home)
}

internal fun serverKey(base: String, email: String, home: ServerHome) = ServerKey("server-" +
    photoDigest("$base\u0000$email\u0000${home.id}".toByteArray()) + ".db")

internal class ServerVault(private val file: EncryptedAccountFile) {
    @Synchronized fun load() = file.read()?.let {
        val base = requireNotNull(serverAddress(it.required("base", 2048)))
        val approved = it.opt("confirmedHttp") as? String
        // A previous debug loopback session has no consent. Keep its offline
        // kitchen but require a new sign-in before sending any requests.
        if (!base.isHttps && approved != base.toString()) return@let null
        ServerSession(base, it.required("email", 320), it.required("token"),
            it.optJSONArray("automatic")?.let { keys -> List(keys.length()) { index -> keys.getString(index) }.toSet() }.orEmpty(),
            approved,
            it.optJSONArray("background")?.let { keys -> List(keys.length()) { index -> keys.getString(index) }.toSet() }.orEmpty())
    }
    @Synchronized fun save(session: ServerSession) {
        file.write(JSONObject().put("base", session.base.toString()).put("email", session.email).put("token", session.token)
            .put("confirmedHttp", session.confirmedHttp).put("automatic", JSONArray(session.automatic))
            .put("background", JSONArray(session.background)))
    }
    @Synchronized fun clear() = file.clear()
    @Synchronized fun clearIfCurrent(session: ServerSession) {
        val current = load() ?: return
        if (current.base == session.base && current.email == session.email && current.token == session.token) clear()
    }
}

internal interface ServerReader {
    val session: ServerSession
    fun homes(): List<ServerHome>
    fun rows(home: ServerHome, operation: String, month: String? = null): JSONObject
    fun photo(path: String): ByteArray
}

internal interface ServerWriter : ServerReader {
    fun attachCommunityPhoto(recipe: String, storage: String): Unit = throw ServerIssue("Update your kitchen server.")
    fun createCommunityCopy(args: JSONObject): String = throw ServerIssue("Update your kitchen server.")
    fun community(operation: String, args: JSONObject): JSONObject = throw ServerIssue("Community isn’t supported.")
    suspend fun generateIdea(args: JSONObject): JSONObject = throw ServerIssue("Recipe ideas aren’t supported.")
    fun commit(batch: JSONObject): JSONObject
    fun upload(bytes: ByteArray): String
    fun absent(home: ServerHome, records: JSONArray): Set<String>
}

internal class CompanionClient(override val session: ServerSession, private val job: Job? = null) : ServerWriter {
    private val http by lazy {
        val client = transport.forServer(session.base, session.confirmedHttp)
        if (job == null) client else client.newBuilder().addInterceptor { chain ->
            job.ensureActive()
            chain.proceed(chain.request())
        }.callTimeout(10, TimeUnit.SECONDS).build()
    }
    private val ideaHttp by lazy {
        http.newBuilder().readTimeout(55, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    }

    companion object {
        private const val COOKIE = "sous_chef_session"
        private val transport by lazy {
            OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).callTimeout(25, TimeUnit.SECONDS).build()
        }

        private fun request(base: HttpUrl, path: String, body: JSONObject?, session: ServerSession? = null): Request {
            require(session == null || session.base == base)
            val target = base.newBuilder().addPathSegments(path).build()
            val builder = Request.Builder().url(target).header("Accept", "application/json")
                .header("Cache-Control", "no-store").header("User-Agent", "SousChef-Android/${BuildConfig.VERSION_NAME}")
            if (session != null) builder.header("Cookie", "$COOKIE=${session.token}")
            if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
            return builder.build()
        }

        private fun OkHttpClient.json(req: Request, limit: Int = 12_000_000, idea: Boolean = false,
                                      call: okhttp3.Call = newCall(req), sessionCookie: ((String) -> Unit)? = null): JSONObject =
            call.execute().use { response ->
                if (response.code == 401 && req.header("Cookie") != null) throw ServerSessionEnded()
                if (response.isRedirect) throw ServerIssue("Enter the final server address. Redirects aren’t followed.")
                if (response.code == 408 || response.code in 500..599)
                    throw IOException("Temporary server failure")
                if (response.code != 200) {
                    val detail = if (response.code == 400) runCatching {
                        JSONObject(RecipeWeb.read(response.body!!.byteStream(), 8192, false).toString(Charsets.UTF_8))
                            .optString("error")
                    }.getOrNull() else null
                    if (idea) throw ideaProblem(detail)
                    throw ServerIssue(when (detail) {
                        "Import review changed" -> "The server kitchen changed. Refresh, then review the import again."
                        "Publication changed" -> "The server recipe changed. Review it again before sharing."
                        "Community account changed" -> "Your linked Community account changed. Reopen sharing."
                        "Only the original publisher can update this publication" -> "Only the original publisher can edit this publication."
                        "Unknown operation" -> "Update your Sous Chef server to sync edits. Downloads still work."
                        "This meal is already marked cooked" -> "Another cook already marked this meal cooked. Check the result to refresh your kitchen."
                        "Planned meal changed", "Planned meal not found", "Recipe not found" ->
                            "The meal or recipe changed. Check the result and review the current plan."
                        "Pantry unit changed" -> "A pantry unit changed on the server. Review your local amount and unit before syncing again."
                        "Server item removed" -> "An edited item was deleted on the server. Keep a new copy or remove the local item before syncing."
                        "Invalid email or password" -> "Check your email and password."
                        "Registration is closed" -> "This server is closed to new accounts."
                        "Unable to create account with those details" -> "Couldn’t create this account. Try signing in."
                        "Permission denied" -> "You no longer have access to this server kitchen."
                        else -> "The server couldn’t complete the request. Check the address and your access."
                    }, unknownOperation = detail == "Unknown operation")
                }
                val data = JSONObject(RecipeWeb.read(response.body!!.byteStream(), limit, false).toString(Charsets.UTF_8))
                if (sessionCookie != null) {
                    val cookie = Cookie.parseAll(req.url, response.headers).singleOrNull {
                        it.name == COOKIE && it.matches(req.url) && it.expiresAt > System.currentTimeMillis()
                    } ?: throw ServerIssue("The server did not start a session.")
                    sessionCookie(cookie.value)
                }
                data
            }

        fun authenticate(address: String, email: String, password: String, create: Boolean, name: String,
                         confirmedHttp: String? = null): CompanionClient {
            val base = serverAddress(address) ?: throw ServerIssue("Enter the HTTPS address of your Sous Chef server.")
            val http = transport.forServer(base, confirmedHttp)
            val user = email.trim().lowercase()
            if (!validCommunityEmail(user)) throw ServerIssue("Enter your email address.")
            if (password.isEmpty() || password.length > 128 || (create && password.length < 8))
                throw ServerIssue("Check your password. New passwords need 8–128 characters.")
            val status = http.json(request(base, "api/auth", null), 8192)
            if (status.opt("authenticated") != false || status.optBoolean("demoMode"))
                throw ServerIssue("Connect a private Sous Chef server.")
            val body = JSONObject().put("flow", if (create) "signUp" else "signIn")
                .put("email", user).put("password", password)
            if (create) body.put("name", name.trim().take(100))
            var token: String? = null
            val result = http.json(request(base, "api/auth", body), 8192) { token = it }
            if (result.opt("signingIn") != true) throw ServerIssue("Sign-in wasn’t completed.")
            return CompanionClient(ServerSession(base, user, requireNotNull(token), confirmedHttp = confirmedHttp))
        }
    }

    fun signOut() {
        http.json(request(session.base, "api/auth", JSONObject().put("flow", "signOut"), session), 8192)
    }

    // Some operations create records or consume credits. Even a 503 with
    // Retry-After: 0 must return control to the caller before another attempt.
    private fun oneShot(post: Request): Request {
        val original = requireNotNull(post.body)
        val once = object : okhttp3.RequestBody() {
            override fun isOneShot() = true
            override fun contentType() = original.contentType()
            override fun contentLength() = original.contentLength()
            override fun writeTo(sink: okio.BufferedSink) = original.writeTo(sink)
        }
        return post.newBuilder().post(once).build()
    }

    internal fun call(path: String, args: JSONObject = JSONObject()): Any {
        val body = JSONObject().put("path", path).put("args", args)
        val req = request(session.base, "api/kitchen", body, session)
        return http.json(if (path.startsWith("community:")) oneShot(req) else req,
            idea = path == "recipeIdeas:preview").get("value")
    }

    // Legacy Community saves have no household parameter. The ordinary
    // recipe endpoint supports explicit scope, even on the earliest servers.
    override fun createCommunityCopy(args: JSONObject): String {
        require(args.required("householdId").isNotBlank() && args.getString("visibility") == "private")
        val body = JSONObject().put("path", "recipes:create").put("args", args)
        val req = oneShot(request(session.base, "api/kitchen", body, session))
        return http.json(req, 8192).required("value").also { require(it.matches(Regex("[a-zA-Z0-9_-]+"))) }
    }

    override fun attachCommunityPhoto(recipe: String, storage: String) {
        val body = JSONObject().put("path", "storage:saveStorageId")
            .put("args", JSONObject().put("recipeId", recipe).put("storageId", storage))
        val req = oneShot(request(session.base, "api/kitchen", body, session))
        val result = http.json(req, 8192).getJSONObject("value")
        require(result.required("url") == "/api/files/$storage")
    }

    override fun community(operation: String, args: JSONObject) =
        call("community:$operation", args) as JSONObject

    override fun homes(): List<ServerHome> {
        val rows = call("households:list") as JSONArray
        if (rows.length() == 0) throw ServerIssue("Create a kitchen on the web server first.")
        require(rows.length() <= 500)
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            ServerHome(row.id(), row.required("name"), row.required("role"), row.getBoolean("isCurrent"))
        }.also { require(it.distinctBy(ServerHome::id).size == it.size) }
    }

    override fun rows(home: ServerHome, operation: String, month: String?): JSONObject {
        val args = JSONObject().put("householdId", home.id)
        if (month != null) args.put("month", month)
        return call(operation, args) as JSONObject
    }

    // Called on the IO dispatcher. Even a 503 with Retry-After must not
    // automatically replay a request that may have spent provider credit.
    override suspend fun generateIdea(args: JSONObject): JSONObject {
        val body = JSONObject().put("path", "recipeIdeas:generateReviewed").put("args", args)
        val post = request(session.base, "api/kitchen", body, session)
        val req = oneShot(post)
        val call = ideaHttp.newCall(req)
        return kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching {
                http.json(req, 160_000, idea = true, call = call).getJSONObject("value")
            })
        }
    }

    override fun commit(batch: JSONObject) = call("companion:commit", batch) as JSONObject

    override fun absent(home: ServerHome, records: JSONArray): Set<String> {
        val result = call("companion:absent", JSONObject().put("householdId", home.id)
            .put("records", records)) as JSONObject
        val ids = result.getJSONArray("ids")
        return List(ids.length()) { ids.getString(it) }.toSet()
    }

    override fun upload(bytes: ByteArray): String {
        val base = session.base
        val mime = when {
            bytes.take(2) == listOf(0xff.toByte(), 0xd8.toByte()) -> "image/jpeg"
            bytes.take(2) == listOf(0x89.toByte(), 0x50.toByte()) -> "image/png"
            bytes.take(4).toByteArray().decodeToString() == "RIFF" -> "image/webp"
            bytes.take(3).toByteArray().decodeToString() == "GIF" -> "image/gif"
            else -> throw ServerIssue("Choose a JPEG, PNG, GIF or WebP image before syncing.")
        }
        val request = request(base, "api/files", null, session).newBuilder()
            .header("Origin", base.newBuilder().encodedPath("/").build().toString().removeSuffix("/"))
            .post(bytes.toRequestBody(mime.toMediaType())).build()
        return http.json(request, 8192).required("storageId")
    }

    override fun photo(path: String): ByteArray {
        // Resolve only the server's file route. Never present a cookie to a
        // user-supplied absolute URL, redirect, or unrelated server endpoint.
        require(Regex("/api/files/[A-Za-z0-9_-]{1,256}").matches(path))
        val req = request(session.base, path.drop(1), null, session)
        return http.newCall(req).execute().use {
            if (it.code == 401) throw ServerSessionEnded()
            if (!it.isSuccessful) throw ServerIssue("Couldn’t download a kitchen photo. Try again.")
            RecipeWeb.read(it.body!!.byteStream(), 8_000_000, false)
        }
    }
}
