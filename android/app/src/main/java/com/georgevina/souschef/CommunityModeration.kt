package com.georgevina.souschef

import org.json.JSONObject

// Matches the native iOS client's moderator API. No general account screen
// exposes queue data, and the service authorizes each operation separately.
internal enum class ReportStatus { Open, Actioned, Dismissed }
internal enum class ModeratorAction(val wire: String) {
    Dismiss("dismiss"), RemoveRecipe("remove_recipe"), RemoveTip("remove_tip"), BanUser("ban_user")
}
internal data class ReportedRecipe(val id: String, val title: String, val author: PublicCook,
                                   val visibility: String, val underReview: Boolean)
internal data class ModeratorReport(
    val owner: Publisher, val id: String, val status: ReportStatus, val createdAt: String, val reason: ReportReason,
    val note: String?, val reportCount: Int, val recipe: ReportedRecipe?, val tip: PublicTip?,
    val resolution: String?, val resolvedAt: String?
)
internal data class ReportPage(val reports: List<ModeratorReport>, val cursor: String?)

private fun JSONObject.optionalText(field: String, max: Int): String? =
    if (isNull(field)) null else required(field, max)

internal fun JSONObject.moderatorReport(owner: Publisher, status: ReportStatus): ModeratorReport {
    require(required("status") == status.name.lowercase())
    val reason = ReportReason.entries.single { it.name.lowercase() == required("reason") }
    val recipe = if (isNull("recipe")) null else getJSONObject("recipe").let {
        ReportedRecipe(it.id(), it.required("title", 500), it.getJSONObject("author").cook(),
            it.required("visibility"), it.getBoolean("underReview"))
    }
    val tip = if (isNull("tip")) null else getJSONObject("tip").let {
        PublicTip(it.getJSONObject("author").cook(), it.getInt("rating").also { rating -> require(rating in 1..5) },
            it.optionalText("tip", 1000).orEmpty(), it.id())
    }
    return ModeratorReport(owner, id(), status, required("createdAt"), reason, optionalText("note", 500),
        getInt("reportCount").also { require(it >= 0) }, recipe, tip,
        optionalText("resolution", 200), optionalText("resolvedAt", 100))
}

internal suspend fun CommunityAccount.moderatorReports(owner: Publisher, status: ReportStatus = ReportStatus.Open,
                                                       cursor: String? = null): ReportPage {
    val active = state.value
    require(active.publisher == owner && active.moderator && !active.busy)
    require(cursor == null || cursor.length in 1..4000)
    val result = post(owner.origin, owner.cook, "v2/mod/reports",
        JSONObject().put("status", status.name.lowercase()).put("cursor", cursor))
    return ReportPage(result.rows("reports", 30) { it.moderatorReport(owner, status) }, result.nextCursor(cursor))
}

internal suspend fun CommunityAccount.resolveReport(owner: Publisher, report: ModeratorReport,
                                                   action: ModeratorAction, reason: String? = null) {
    val active = state.value
    require(active.publisher == owner && active.moderator && !active.busy && report.owner == owner && report.status == ReportStatus.Open)
    val result = post(owner.origin, owner.cook, "v2/mod/resolve", report.resolutionBody(action, reason))
    if (result.opt("success") != true) throw CommunityProblem("Couldn’t confirm the action. Refresh the reports.")
}

internal fun ModeratorReport.resolutionBody(action: ModeratorAction, reason: String?): JSONObject {
    require(status == ReportStatus.Open && (action != ModeratorAction.RemoveTip || tip != null))
    val note = reason?.trim()?.takeIf { it.isNotBlank() }
    require(note == null || note.length <= 200)
    return JSONObject().put("reportId", id).put("action", action.wire).put("reason", note)
}
