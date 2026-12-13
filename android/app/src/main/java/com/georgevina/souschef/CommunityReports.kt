package com.georgevina.souschef

import org.json.JSONObject
import java.io.IOException

internal enum class ReportReason(val label: String) {
    Offensive("Offensive or hateful"), Harassment("Harassment"), Sexual("Sexual content"),
    Spam("Spam or scam"), Dangerous("Dangerous or unsafe food advice"), Copyright("Copyright"), Other("Other")
}

internal const val COMMUNITY_GUIDELINES = "https://souschefkitchen.app/community-guidelines/"
internal const val REPORT_EMAIL = "community@souschefkitchen.app"
internal enum class ReportOutcome { Received, Email }

internal data class ReportTarget(val origin: String, val listing: Publication, val tip: PublicTip? = null,
                                 val legacy: Boolean = false) {
    val kind get() = if (tip == null) "recipe" else "tip"
    val author get() = tip?.author ?: listing.author
    val subject get() = "Sous Chef community report: ${listing.id}"

    fun mail(reason: ReportReason, note: String): String = buildString {
        appendLine("Recipe ID: ${listing.id}")
        appendLine("Title: ${listing.title}")
        appendLine("Author: ${listing.author.name} (${listing.author.id})")
        if (!origin.startsWith("companion-")) {
            appendLine("Community service: $origin")
            appendLine("Recipe link: $origin/api/${if (legacy) "v1" else "v2"}/recipes/${listing.id}")
        }
        tip?.let { appendLine("Tip by ${it.author.name} (${it.id}): ${it.text}") }
        appendLine("Reason: ${reason.label}")
        appendLine("Note: ${note.trim().ifEmpty { "None" }}")
        append("App version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) (Android)")
    }

    fun payload(viewer: String?, reason: ReportReason, note: String, key: String?): JSONObject {
        val id = Regex("[a-zA-Z0-9_-]{1,256}")
        require(id.matches(listing.id) && (tip == null || id.matches(tip.id)))
        require(author.id != viewer && !author.own && note.length <= 500)
        return JSONObject().put("recipeId", listing.id).put("clientKey", key)
            .put("reason", reason.name.lowercase()).apply {
                if (tip != null) put("tipId", tip.id)
                if (note.isNotBlank()) put("note", note.trim())
            }
    }
}

internal fun reportResult(reply: CommunityReply, signedIn: Boolean): ReportOutcome = when (reply.status) {
    in 200..299 -> if (reply.data.opt("success") == true) ReportOutcome.Received else throw IOException()
    405, 501 -> ReportOutcome.Email
    401 -> if (signedIn) throw ConnectionExpired() else throw CommunityProblem("This service requires sign-in.")
    404 -> throw CommunityProblem("This recipe or tip is no longer available.")
    429 -> throw CommunityProblem("Too many reports. Try again later.")
    else -> throw IOException()
}
