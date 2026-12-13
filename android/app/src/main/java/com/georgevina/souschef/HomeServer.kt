package com.georgevina.souschef

import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

// Only this reserved transport name has an HTTP exception in the release
// network policy. It has no public DNS entry and never goes on the wire.
// Each client is bound to one confirmed server, with its own connection pool.
internal const val HOME_TRANSPORT = "companion.invalid"

private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
private val numeric = Regex("(?:0x[0-9a-f]*|[0-9]+)")
private val homeSuffixes = listOf(".local", ".lan", ".home.arpa", ".internal", ".ts.net", ".localhost")

private fun homeAddress(address: InetAddress): Boolean {
    if (address.isLoopbackAddress || address.isLinkLocalAddress) return true
    val bytes = address.address.map { it.toInt() and 255 }
    return if (bytes.size == 4) address.isSiteLocalAddress ||
        bytes[0] == 100 && bytes[1] in 64..127
    else bytes.size == 16 && bytes[0] in 252..253
}

// No DNS lookups on the form. HttpUrl has already parsed and canonicalized
// bracketed IPv6 literals. Reject ambiguous numeric names and shorthand IPv4.
internal fun homeHost(host: String): Boolean {
    if (':' in host) return runCatching { homeAddress(InetAddress.getByName(host)) }.getOrDefault(false)
    val name = host.removeSuffix(".")
    val parts = name.split('.')
    if (name.length > 253 || parts.any { !label.matches(it) }) return false
    if (parts.all(numeric::matches)) {
        if (parts.size != 4 || host != name) return false
        val bytes = ByteArray(4)
        for ((index, part) in parts.withIndex()) {
            val n = part.toIntOrNull() ?: return false
            if (n !in 0..255 || part != n.toString()) return false
            bytes[index] = n.toByte()
        }
        return homeAddress(InetAddress.getByAddress(bytes))
    }
    return parts.size == 1 || homeSuffixes.any(name::endsWith)
}

internal class HomeDns(private val server: String, private val resolver: Dns = Dns.SYSTEM) : Dns {
    init { require(homeHost(server)) }

    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname != HOME_TRANSPORT) throw UnknownHostException()
        // Validate the exact addresses OkHttp will use on each new connection.
        // Reject mixed responses, including public answers for local names.
        val addresses = resolver.lookup(server)
        if (addresses.isEmpty() || !addresses.all(::homeAddress)) throw UnknownHostException()
        return addresses
    }
}

internal fun OkHttpClient.forServer(base: HttpUrl, confirmedHttp: String?): OkHttpClient {
    if (base.isHttps) {
        require(confirmedHttp == null)
        return this
    }
    if (confirmedHttp != base.toString() || !homeHost(base.host))
        throw ServerIssue("Confirm the local HTTP address before connecting.")
    val authority = base.toString().substringAfter("://").substringBefore('/')
    return newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .dns(HomeDns(base.host))
        .addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            require(!url.isHttps && url.host == base.host && url.port == base.port &&
                url.encodedPath.startsWith(base.encodedPath))
            // Retain the actual HTTP authority for virtual hosts and origin
            // checks. Cookie parsing and storage use the original request URL.
            chain.proceed(request.newBuilder()
                .url(url.newBuilder().host(HOME_TRANSPORT).build())
                .header("Host", authority).build())
        }.build()
}
