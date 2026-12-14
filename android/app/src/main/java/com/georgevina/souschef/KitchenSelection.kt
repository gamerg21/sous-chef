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

// Keep the exact database in place. A fresh cloud zone with the same name
// must never reconcile against the previous zone's records or receipts.
internal data class OfflineKitchen(override val database: String, val savedAt: Long) : KitchenSource {
    init { require(filename.matches(database) && savedAt > 0) }
    // The file name hashes the Apple account, owner, zone and environment.
    // Only a later cache of that exact owner can receive this copy.
    fun belongsTo(owner: HouseholdKey): Boolean {
        if (owner.shared || owner.revision == 0) return false
        val previous = database.removeSuffix(".db").substringAfterLast('-').toIntOrNull() ?: 0
        return previous < owner.revision && owner.copy(revision = previous).database == database
    }

    companion object { val filename = Regex("""household-[a-f0-9]{64}(-[1-9][0-9]*)?\.db""") }
}

internal class KitchenSelection(context: Context) {
    private val app = context.applicationContext
    private val file = AtomicFile(File(context.noBackupFilesDir, "selected-kitchen"))

    private val retained = File(app.noBackupFilesDir, "offline-kitchens")
    private fun marker(name: String) = File(retained, name)

    private fun saved(name: String): OfflineKitchen? {
        val file = marker(name)
        if (!file.exists()) return null
        return OfflineKitchen(name, file.lastModified())
    }

    fun detached(key: HouseholdKey) = !key.shared && marker(key.database).exists()

    fun canRestore(copy: OfflineKitchen, key: HouseholdKey): Boolean = synchronized(KitchenWidgets) {
        copy.belongsTo(key) && !detached(key) && saved(copy.database) == copy &&
            app.getDatabasePath(copy.database).isFile
    }

    fun copies(): List<OfflineKitchen> = synchronized(KitchenWidgets) {
        retained.list().orEmpty().mapNotNull { name ->
            runCatching { saved(name) }.getOrNull()?.takeIf { app.getDatabasePath(it.database).isFile }
        }.sortedByDescending { it.savedAt }
    }

    // The marker is the commit point. Even process death before updating
    // the selection will reopen this kitchen offline on the next launch.
    fun retain(key: HouseholdKey): OfflineKitchen = synchronized(KitchenWidgets) {
        require(!key.shared && app.getDatabasePath(key.database).isFile)
        check(retained.isDirectory || retained.mkdirs())
        val file = marker(key.database)
        check(file.createNewFile() || file.isFile)
        requireNotNull(saved(key.database))
    }

    fun bind(gateway: CloudGateway): CloudGateway = synchronized(KitchenWidgets) {
        if (gateway.key.shared) return@synchronized gateway
        var active = gateway.key.copy(revision = 0)
        while (marker(active.database).exists()) active = active.copy(revision = active.revision + 1)
        if (active == gateway.key) gateway else object : CloudGateway by gateway {
            override val key = active
        }
    }

    fun current(): KitchenSource? = synchronized(KitchenWidgets) { readSelection() }

    private fun readSelection(): KitchenSource? {
        if (!file.baseFile.exists()) return null
        val value = JSONObject(String(file.readFully(), Charsets.UTF_8))
        if (value.has("server")) return ServerKey(value.getString("server"))
        if (value.has("offline")) {
            val name = value.getString("offline")
            require(OfflineKitchen.filename.matches(name))
            return requireNotNull(saved(name))
        }
        val key = HouseholdKey(value.getString("account"), value.getString("owner"), value.getString("zone"),
            value.getBoolean("shared"), value.getString("environment"), value.optInt("revision"))
        return if (key.shared) key else saved(key.database) ?: key
    }

    fun select(key: KitchenSource?) = synchronized(KitchenWidgets) {
        writeSelection(key)
        TimerAlerts.selectionChanged(app, key)
        ExpiryAlerts.selectionChanged(app, key)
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
            is OfflineKitchen -> {
                require(saved(key.database) == key)
                JSONObject().put("offline", key.database)
            }
            is ServerKey -> JSONObject().put("server", key.database)
            is HouseholdKey -> JSONObject().put("account", key.account).put("owner", key.owner)
                .put("zone", key.zone).put("shared", key.shared).put("environment", key.environment)
                .put("revision", key.revision)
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

// Only the type of decision is reported over the verified channel.
internal enum class HouseholdReview(val wire: String) {
    Purchase("purchase"), Amount("amount"), Recipe("recipe")
}

internal val KitchenState.householdReview: HouseholdReview? get() = when {
    checkoutPending -> HouseholdReview.Purchase
    amountPending -> HouseholdReview.Amount
    recipePending -> HouseholdReview.Recipe
    else -> null
}

internal interface HouseholdConnection : AutoCloseable {
    // Explicit cancellation can also notify Chrome. Normal teardown follows a result.
    fun cancel() = close()

    // Available only until the first browser response or explicit cancellation.
    val unsentInvitation: KitchenInvitation? get() = null
    val creating: Boolean get() = false
    val removing: Boolean get() = false
    val restoring: Boolean get() = false
    // Only offers a local review. Never authorizes copying any record.
    val reviewLocal: Boolean? get() = null
    fun open(): CloudGateway
    // Only a verified, confirmed departure can negotiate this optional second read.
    fun openPersonalAfterExit(): CloudGateway? = null
    fun finish(success: Boolean)
    fun finishReview(review: HouseholdReview) = finish(false)
}

internal fun syncMessage(error: Throwable): String = when ((error as? CloudFailure)?.code) {
    "ACCOUNT_CHANGED", "WRONG_HOUSEHOLD" -> "The Apple Account or household changed. Reconnect with the original account to verify your updates."
    "INVALID_INVITATION" -> "Couldn’t verify this invitation. Check the Apple Account or ask for a new link."
    "JOIN_UNCONFIRMED" -> "Couldn’t confirm whether you joined. Reopen the invitation with the same Apple Account and choose “I already joined” to check access."
    "OWN_HOUSEHOLD" -> "This is your own kitchen. Send the invitation to someone else."
    "CHECKOUT_CONFLICT" -> CHECKOUT_NOTICE
    "CHECKOUT_EDITED" -> "A grocery changed on another device. Review purchases in Sync and Storage before syncing again."
    "AMOUNT_CONFLICT" -> AMOUNT_NOTICE
    "RECIPE_CONFLICT" -> RECIPE_NOTICE
    "KITCHEN_CHANGED" -> "The kitchen changed. Sync and review it again before removing it."
    "REMOVAL_UNCONFIRMED" -> "Couldn’t verify removal. Your offline copy is safe. Reconnect from your local kitchen to check iCloud."
    "UNSENT_CHANGES" -> "Sync pending changes and verify the last update before leaving."
    "KITCHEN_IN_USE" -> "Finish cooking or reviewing shared recipes before leaving."
    "SHARE_CHANGED" -> "Household membership changed. Sync and review the latest list."
    "ALREADY_INVITED" -> "Already invited. Open Manage household to resend the invitation."
    "OWNER_UNCONFIRMED" -> "Couldn’t confirm the household change. Sync before retrying."
    "LEAVE_UNCONFIRMED" -> "Couldn’t confirm whether you left. Your copy is still here. Sync to check your access."
    "TEST_MARKER_REQUIRED" -> "The test kitchen marker is missing. Sync stopped."
    "WRITE_CONFLICT" -> "Someone changed this kitchen again. Your edits are still on this device. Sync again to merge them."
    "CONFLICT", "ATOMIC_REJECTED" -> "iCloud rejected the update. Changes are still on this device. Retry sync."
    "WRITE_DENIED" -> "iCloud didn’t allow this change. Your edits are still on this device."
    "ACCESS_UNCONFIRMED", "PERMISSION_FAILURE" -> "Couldn’t verify access. Your copy is still on this device. Check your account and sync again."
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
