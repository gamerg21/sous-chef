package com.georgevina.souschef

import androidx.core.database.sqlite.transaction
import java.io.IOException

// A v1 server cannot look up a saved copy by publication. Persist the
// attempt before posting, then keep the exact returned recipe ID even if
// the mirror refresh fails. Only explicit confirmation can retry a lost POST.
internal class UnconfirmedCopy(val attempt: String) : IOException()

internal fun KitchenStore.createLegacyCopy(api: ServerWriter, home: ServerHome, detail: PublishedRecipe,
                                          retry: String?, active: () -> Unit): String {
    require(detail.legacy && source == api.session.key(home) && serverHome()?.id == home.id)
    val key = "community:${detail.origin}:${detail.listing.id}"
    val db = writableDatabase
    fun receipt() = db.rawQuery("SELECT remoteId FROM server_imports WHERE copyId=?", arrayOf(key)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    val previous = receipt()
    if (previous != null) {
        if (!previous.startsWith("pending:")) return previous
        if (previous != retry) throw UnconfirmedCopy(previous)
    } else require(retry == null)
    active()
    if (api.homes().none { it.id == home.id }) throw CommunityProblem("This kitchen is no longer available.")
    val args = publicSnapshot(detail.recipe, null, true)
    args.remove("version")
    args.put("visibility", "private").put("householdId", home.id)
    // Old servers interpret this prefix as a private pantry mapping.
    val lines = args.getJSONArray("ingredients")
    for (i in 0 until lines.length()) {
        val line = lines.getJSONObject(i)
        val note = line.optString("note").replace(Regex("""^(\s*MAPPING:)+""", RegexOption.IGNORE_CASE), "").trim()
        line.put("note", note.ifEmpty { null })
    }
    val attempt = "pending:" + newId()
    active()
    db.transaction {
        check(previous == receipt())
        execSQL("INSERT OR REPLACE INTO server_imports(copyId, remoteId) VALUES (?,?)", arrayOf(key, attempt))
    }
    val id = try {
        api.createCommunityCopy(args).also { require(it.matches(Regex("[A-Za-z0-9_-]{1,256}"))) }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (_: Exception) { throw UnconfirmedCopy(attempt) }
    db.transaction {
        check(receipt() == attempt)
        execSQL("UPDATE server_imports SET remoteId=? WHERE copyId=?", arrayOf(id, key))
    }
    // Supplying photoUrl to recipes:create omits the mediaAssets link,
    // leaving other members unable to open the photo. Only attach after
    // recording the recipe receipt. Never replay a lost attachment.
    detail.image?.let { image ->
        try {
            active()
            val storage = api.upload(image)
            require(storage.matches(Regex("[A-Za-z0-9_-]{1,150}")))
            active()
            api.attachCommunityPhoto(id, storage)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {
            throw CommunityProblem("The server saved the recipe but couldn’t confirm its photo. Tap Save recipe again to download the saved copy.")
        }
    }
    return id
}

internal fun KitchenStore.linkLegacyCopy(detail: PublishedRecipe, local: String) = writableDatabase.transaction {
    val row = detail.listing
    val linked = communityLinks()[detail.origin to row.id]
    if (linked == null) {
        execSQL("INSERT INTO community_links(origin,remote,revision,recipe,author) VALUES(?,?,?,?,?)",
            arrayOf<Any>(detail.origin, row.id, 0, local, row.author.id))
        val recipe = recipes().single { it.id == local }
        saveRecipe(recipe.copy(communityAuthor = row.author.name))
    } else check(linked == local)
}
