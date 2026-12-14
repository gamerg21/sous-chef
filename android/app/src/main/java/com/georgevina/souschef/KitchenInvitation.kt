package com.georgevina.souschef

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

// An invitation belongs to one in-memory review. Keep it out of recipe
// storage, saved navigation state, logs, launch URLs and clipboard history.
internal class KitchenInvitation private constructor(val code: String, val retryMessage: String? = null) {
    fun retryAfter(reason: String?): KitchenInvitation? {
        val message = when (reason) {
            "SITE_UNAVAILABLE" -> "Chrome couldn’t verify the Sous Chef site. Check your connection and try again."
            "BROWSER_UNAVAILABLE" -> "Chrome couldn’t open. Check that Chrome is installed and enabled."
            "CHANNEL_CLOSED", "TIMEOUT" -> "The connection to Chrome was interrupted. Check your connection and try again."
            else -> return null
        }
        return KitchenInvitation(code, message)
    }

    companion object {
        private val link = Regex("""https://(?:souschefkitchen\.app/join/?#|www\.icloud\.com/share/)([A-Za-z0-9_-]{8,128})""")
        private val candidate = Regex("""(?i)https?://(?:souschefkitchen\.app/join\b|www\.icloud\.com/share\b)""")
        private val urls = Regex("""(?i)https?://""")

        fun parse(value: String) = link.matchEntire(value.trim())?.let { KitchenInvitation(it.groupValues[1]) }

        // iOS Messages adds a sentence before the link. Require a single
        // standalone URL at the end, and never trust an embedded title.
        fun receive(intent: Intent, text: String?, offer: (KitchenInvitation?) -> Unit): Boolean {
            val input = when (intent.action) {
                Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("https://souschefkitchen.app/join") }
                Intent.ACTION_SEND -> text ?: runCatching {
                    intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri?.toString()
                }.getOrNull()
                else -> null
            } ?: return false
            val match = candidate.find(input) ?: return false
            val start = match.range.first
            val labelled = intent.action == Intent.ACTION_SEND && start > 0 && input[start - 1].isWhitespace()
            val invite = if ((start == 0 || labelled) && urls.findAll(input).take(2).count() == 1)
                parse(input.substring(start)) else null
            offer(invite)
            return true
        }
    }
}

internal val LocalInvitationConnection = staticCompositionLocalOf<(Context, KitchenInvitation) -> HouseholdConnection> {
    { context, invite -> CloudTab(context, null, invitation = invite).start() }
}

@Composable
internal fun InvitationReview(kitchen: Kitchen, state: KitchenState, openHousehold: () -> Unit) {
    val invite = kitchen.invitation.value ?: return
    val server = kitchen.serverStatus.value
    if (state.busy || state.syncing || state.householdNotice != null || state.sharedRecipe != null ||
        kitchen.incomingRecipes.isNotEmpty() || kitchen.transferReview.value != null ||
        server.importReview != null || server.syncing || kitchen.mealEditorOpen.value || kitchen.publicationOpen.value) return
    val connect = LocalInvitationConnection.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val problem = when {
        !BuildConfig.CLOUD_TAB -> "This build can’t open iCloud invitations."
        state.error -> "Reopen your kitchen before trying this invitation again."
        state.session?.keep == true -> "Finish cooking before opening this invitation. Your current kitchen hasn’t changed."
        state.selected.startsWith("server-") -> "Disconnect your companion server in Settings, then open the invitation again. Your offline copies stay on this phone."
        else -> null
    }
    val local = state.selected == "local"
    val message = problem ?: when {
        !local -> "Switch to your local kitchen to review this invitation. Your current kitchen and unsent changes stay on this phone. You won’t leave a household."
        else -> invite.retryMessage?.let { "$it\n\n" }.orEmpty() +
            (if (BuildConfig.DEBUG) "Only an Android test kitchen can open in this build. " else "") +
            "Use the invited Apple Account in Chrome. You’ll review the invitation before joining. " +
            "Sync includes any offline edits to that household. Your local kitchen stays separate."
    }
    fun dismiss() {
        if (kitchen.invitation.value === invite) kitchen.invitation.value = null
    }
    AlertDialog(onDismissRequest = ::dismiss, title = { Text("Household invitation") },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            if (problem != null) TextButton(::dismiss) { Text("OK") }
            else TextButton({
                val now = kitchen.state.value
                if (kitchen.invitation.value === invite && now == state && !now.busy && !now.syncing) {
                    if (local) {
                        dismiss()
                        openHousehold()
                        kitchen.exchange(connect(context, invite))
                    } else kitchen.useLocal()
                }
            }) { Text(when {
                !local -> "Switch to local kitchen"
                invite.retryMessage != null -> "Try again"
                else -> "Review in Chrome"
            }) }
        },
        dismissButton = { if (problem == null) TextButton(::dismiss) { Text("Cancel") } })
}
