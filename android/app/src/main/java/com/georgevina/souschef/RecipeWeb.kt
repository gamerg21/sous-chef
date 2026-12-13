package com.georgevina.souschef

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class RecipeReadError(message: String) : IOException(message)

internal class MissingJsonEndpoint : IOException()

internal object RecipeWeb {
    private const val PAGE_LIMIT = 4_000_000
    private const val IMAGE_LIMIT = 8_000_000

    fun link(raw: String): HttpUrl? {
        val text = raw.trim()
        if (text.length > 4096 || !text.startsWith("https://", true) && !text.startsWith("http://", true) ||
            text.any { it.isWhitespace() || it.isISOControl() || it == '\\' } ||
            '@' in text.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')) return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != HttpUrl.defaultPort(url.scheme) ||
            url.host.trimEnd('.').let { !it.contains('.') || it.endsWith(".local") || it.endsWith(".localhost") }) return null
        return url.newBuilder().scheme("https").port(443).fragment(null).build()
    }

    internal fun publicAddress(ip: InetAddress): Boolean {
        if (ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress ||
            ip.isAnyLocalAddress || ip.isMulticastAddress) return false
        val b = ip.address.map { it.toInt() and 255 }
        if (b.size == 16) return b[0] in 32..63 && !(b[0] == 32 && b[1] == 2)
        return b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127) && !(b[0] == 198 && b[1] in 18..19)
    }

    // Check the actual resolved addresses used for the socket, including on
    // redirects and image requests. No cookies, account tokens or JS.
    internal val publicDns = object : Dns {
        override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname).also {
            if (it.isEmpty() || !it.all(::publicAddress)) throw UnknownHostException()
        }
    }

    private val client by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
            .dns(publicDns)
            .callTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                var request = chain.request()
                var redirects = 0
                while (true) {
                    val host = request.url.host
                    // Some HTTP clients skip custom DNS for literal addresses.
                    if (host.all { it.isDigit() || it == '.' } && !publicAddress(InetAddress.getByName(host)))
                        throw IOException("Invalid address")
                    val response = chain.proceed(request)
                    if (!response.isRedirect || request.header("Accept") == "application/json" ||
                        host == "images.openfoodfacts.org") return@addInterceptor response
                    val location = response.use { it.header("Location") }
                    val target = location?.let { request.url.resolve(it) }?.let { link(it.toString()) }
                    if (target == null || ++redirects > 5) throw IOException("Invalid redirect")
                    request = request.newBuilder().url(target).build()
                }
                @Suppress("UNREACHABLE_CODE")
                error("Unreachable")
            }.build()
    }

    internal fun read(stream: InputStream, limit: Int, truncate: Boolean): ByteArray {
        val buffer = ByteArray(16_384)
        val bytes = ByteArrayOutputStream()
        while (bytes.size() < limit) {
            val n = stream.read(buffer, 0, minOf(buffer.size, limit - bytes.size()))
            if (n < 0) break
            bytes.write(buffer, 0, n)
        }
        if (!truncate && bytes.size() == limit && stream.read() >= 0) throw IOException("Image too large")
        return bytes.toByteArray()
    }

    suspend fun json(url: HttpUrl) = fetch(url, false, true).second.toString(Charsets.UTF_8)

    private suspend fun fetch(url: HttpUrl, image: Boolean, json: Boolean = false): Pair<String, ByteArray> =
        suspendCancellableCoroutine { continuation ->
            val accept = if (json) "application/json" else if (image) "image/*" else "text/html, application/xhtml+xml"
            val product = (json && url.host == "world.openfoodfacts.org") ||
                (image && url.host == "images.openfoodfacts.org")
            val call = client.newCall(Request.Builder().url(url).header("Accept", accept)
                .header("User-Agent", if (product) "SousChef-Android/0.1.0 (https://github.com/gamerg21/sous-chef)"
                    else "SousChef/1.0 (Android; recipe import)").build())
            if (product) call.timeout().timeout(8, TimeUnit.SECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (product && it.code == 404) throw ProductMissing()
                            if (json && !product && it.code in setOf(404, 405, 501)) throw MissingJsonEndpoint()
                            val body = it.body
                            if (!it.isSuccessful || body == null) throw IOException("Could not open resource")
                            val limit = if (product) 512_000 else if (json) 12_000_000 else if (image) IMAGE_LIMIT else PAGE_LIMIT
                            val data = read(body.byteStream(), limit, !image && !json)
                            continuation.resume(it.request.url.toString() to data)
                        }
                    } catch (e: IOException) { continuation.resumeWithException(e) }
                }
            })
        }

    suspend fun fromLink(input: String, model: DeviceModel? = null): ImportedRecipe {
        val url = link(input) ?: throw RecipeReadError("Enter a full public recipe link starting with https://")
        val (finalUrl, bytes) = try { fetch(url, false) } catch (_: IOException) {
            throw RecipeReadError("Couldn’t open ${url.host}. Check the link or paste the recipe text.")
        }
        return RecipeImporter.page(bytes.toString(Charsets.UTF_8), finalUrl, allowReading = model != null)
            ?.withDeviceReading(model)?.takeIf { it.draft.ingredients.isNotEmpty() }
            ?: throw RecipeReadError("No recipe found on ${url.host}. Try pasting the ingredients and steps.")
    }

    suspend fun photo(url: String): ByteArray = fetch(link(url) ?: throw IOException("Invalid photo link"), true).second
}
