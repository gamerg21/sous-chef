package com.georgevina.souschef

import android.content.Intent
import java.net.URI

// Publication IDs are case-sensitive. Use the same grammar as the detail
// API and decode only one path component, without normalizing dot segments.
internal object CommunityLink {
    private const val host = "souschefkitchen.app"
    val validId = Regex("[A-Za-z0-9_-]{1,256}")
    private val path = Regex("/r/([^/]+)/?")
    private val candidate = Regex("""(?i)https?://(?:[^/\s]*@)?souschefkitchen\.app(?::[^/\s]*)?/r\b""")
    private val urls = Regex("""(?i)https?://""")

    fun parse(value: String): String? {
        if (value.length > 4096) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) ||
            !(uri.rawAuthority.equals(host, true) || uri.rawAuthority.equals("$host:443", true))) return null
        val segment = path.matchEntire(uri.rawPath)?.groupValues?.get(1) ?: return null
        return android.net.Uri.decode(segment).takeIf(validId::matches)
    }

    fun url(id: String) = id.takeIf(validId::matches)?.let { "https://$host/r/$it" }

    // A title can precede the URL in a plain-text share. Leave structured
    // recipes and ordinary web links for the recipe import queue.
    fun receive(intent: Intent, text: String?, offer: (String?) -> Unit): Boolean {
        val input = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> {
                if (intent.type != "text/plain" && intent.type != "text/uri-list") return false
                text ?: runCatching {
                    intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri?.toString()
                }.getOrNull()
            }
            else -> null
        } ?: return false
        val start = candidate.find(input)?.range?.first ?: return false
        val labelled = intent.action == Intent.ACTION_SEND && start > 0 && input[start - 1].isWhitespace()
        offer(if ((start == 0 || labelled) && urls.findAll(input).take(2).count() == 1)
            parse(input.substring(start)) else null)
        return true
    }
}

internal class CommunityDelivery {
    private var last: KitchenRequest? = null
    private var receivedAt = 0L

    fun accept(request: KitchenRequest, now: Long): Boolean {
        if (request == last && now - receivedAt in 0L until 2000L) return false
        last = request
        receivedAt = now
        return true
    }
}
