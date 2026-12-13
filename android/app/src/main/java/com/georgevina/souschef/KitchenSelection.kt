package com.georgevina.souschef

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import org.json.JSONObject

// Keep the last selected cache for offline use. Never persist browser session
// information, the invitation, or an Apple token alongside a kitchen.
internal sealed interface KitchenSource { val database: String }

internal data class ServerKey(override val database: String) : KitchenSource {
    init { require(database.matches(Regex("""server-[a-f0-9]{64}\.db"""))) }
}

internal class KitchenSelection(context: Context) {
    private val app = context.applicationContext
    private val file = AtomicFile(File(context.noBackupFilesDir, "selected-kitchen"))

    fun current(): KitchenSource? = synchronized(KitchenWidgets) { readSelection() }

    private fun readSelection(): KitchenSource? {
        if (!file.baseFile.exists()) return null
        val value = JSONObject(String(file.readFully(), Charsets.UTF_8))
        if (value.has("server")) return ServerKey(value.getString("server"))
        return HouseholdKey(value.getString("account"), value.getString("owner"), value.getString("zone"),
            value.getBoolean("shared"), value.getString("environment"))
    }

    fun select(key: KitchenSource?) = synchronized(KitchenWidgets) {
        writeSelection(key)
        // Replace the previous kitchen immediately, before any network finish
        // callback, even if the view model is closed during that callback.
        KitchenWidgets.refresh(app)
    }

    private fun writeSelection(key: KitchenSource?) {
        if (key == null) {
            file.delete()
            return
        }
        val value = when (key) {
            is ServerKey -> JSONObject().put("server", key.database)
            is HouseholdKey -> JSONObject().put("account", key.account).put("owner", key.owner)
                .put("zone", key.zone).put("shared", key.shared).put("environment", key.environment)
        }
        val stream = file.startWrite()
        try {
            stream.write(value.toString().toByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
    }
}

internal interface HouseholdConnection : AutoCloseable {
    val creating: Boolean get() = false
    fun open(): CloudGateway
    // Only a verified, confirmed departure can negotiate this optional second read.
    fun openPersonalAfterExit(): CloudGateway? = null
    fun finish(success: Boolean)
}

internal fun syncMessage(error: Throwable): String = when ((error as? CloudFailure)?.code) {
    "ACCOUNT_CHANGED", "WRONG_HOUSEHOLD" -> "This is a different Apple Account or household. No changes sent."
    "UNSENT_CHANGES" -> "Sync pending changes and verify the last update before leaving."
    "KITCHEN_IN_USE" -> "Finish cooking or reviewing shared recipes before leaving."
    "SHARE_CHANGED" -> "Household membership changed. Sync and review the latest list."
    "ALREADY_INVITED" -> "Already invited. Open Manage household to resend the invitation."
    "OWNER_UNCONFIRMED" -> "Couldn’t confirm the household change. Sync before retrying."
    "LEAVE_UNCONFIRMED" -> "Couldn’t confirm whether you left. Your copy is still here. Sync to check your access."
    "TEST_MARKER_REQUIRED" -> "The test kitchen marker is missing. Sync stopped."
    "CONFLICT", "ATOMIC_REJECTED" -> "iCloud rejected the update. Changes are still on this device. Retry sync."
    "WRITE_DENIED" -> "iCloud didn’t allow this change. Your edits are still on this device."
    "PERMISSION_FAILURE" -> "Couldn’t verify access. Your copy is still on this device. Check your account and sync again."
    "AUTHENTICATION_REQUIRED", "AUTHENTICATION_FAILED", "NOT_AUTHENTICATED" -> "Sign in again to refresh this kitchen."
    "UNCONFIRMED_WRITE" -> "Couldn’t verify the last update. Sync paused to avoid applying it twice."
    "BATCH_TOO_LARGE" -> "A group of linked edits or photos is too large to sync together. Your changes are saved locally."
    "PHOTO_UNAVAILABLE", "PHOTO_MISMATCH", "INVALID_PHOTO_URL", "PHOTO_TOO_LARGE" ->
        "Couldn’t verify a kitchen photo. Check the photo and retry sync."
    "SITE_UNAVAILABLE" -> "Chrome couldn’t verify the Sous Chef iCloud site for this build. No household data was exchanged."
    "BROWSER_UNAVAILABLE" -> "Chrome is required to connect to iCloud on this phone."
    "CHANNEL_CLOSED", "INVALID_FRAME" -> "The browser connection was interrupted. Open Household and retry sync."
    "TIMEOUT" -> "The connection timed out. Start again from Household."
    "KITCHEN_EXISTS" -> "You already have a kitchen. Choose Connect with iCloud to open it."
    "PREVIOUS_KITCHEN" -> "This phone already has a copy for that account. Choose Connect with iCloud to keep your edits."
    "SETUP_UNCONFIRMED" -> "Setup interrupted. Your local kitchen is safe. Try Connect with iCloud before creating again."
    "USER_DELETED_ZONE" -> "This kitchen was removed from iCloud. Your local copy is still here."
    "ZONE_NOT_FOUND" -> "This Apple Account has no matching kitchen. Check the account or use a household invitation."
    "CANCELLED" -> "Sync cancelled."
    else -> "Couldn’t finish syncing. Your local changes are saved. Retry from Household."
}
