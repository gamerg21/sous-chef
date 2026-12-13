package com.georgevina.souschef

import android.content.ContentValues
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun SQLiteDatabase.addCommunityUpdates() {
    execSQL("ALTER TABLE community_links ADD COLUMN dismissed INTEGER NOT NULL DEFAULT 0")
    execSQL("ALTER TABLE community_links ADD COLUMN author TEXT NOT NULL DEFAULT ''")
}

data class CommunityCopy(val origin: String, val remote: String, val revision: Int, val recipe: String,
                         val dismissed: Int = 0, val author: String = "")

internal fun KitchenStore.communityCopies(): Map<Pair<String, String>, CommunityCopy> =
    readableDatabase.rawQuery("SELECT origin,remote,revision,recipe,dismissed,author FROM community_links", null).use {
        buildMap {
            while (it.moveToNext()) {
                val copy = CommunityCopy(it.getString(0), it.getString(1), it.getInt(2), it.getString(3),
                    it.getInt(4), it.getString(5))
                put(copy.origin to copy.remote, copy)
            }
        }
    }

internal data class ServerOffer(val recipeId: String, val remote: String, val saved: Int, val latest: Int, val review: String?)
internal data class CopyUpdate(val kitchen: String, val copy: CommunityCopy, val latest: Int, val recipe: Recipe,
                               val offer: ServerOffer? = null)

internal interface RecipeUpdates {
    val changes: kotlinx.coroutines.flow.StateFlow<UpdateStatus>
    fun refresh()
    fun resolve(update: CopyUpdate, replace: Boolean)
}

// The local recipe owns private fields, source, identity, history and nutrition.
// Carry pantry choices forward by normalized name, even when the cook reorders
// the ingredients. Duplicate names retain distinct IDs and mappings.
private fun Recipe.revised(detail: PublishedRecipe, picture: String?): Recipe {
    val fresh = detail.recipe
    val parts = ingredients.groupBy { normalizeName(it.name) }.mapValues { ArrayDeque(it.value) }
    val mappings = ingredients.filter { it.mappingLabel.isNotBlank() }.groupBy { normalizeName(it.name) }
    val directions = steps.groupBy { it.text.trim() }.mapValues { ArrayDeque(it.value) }
    return copy(title = fresh.title, summary = fresh.summary, tags = fresh.tags, servings = fresh.servings,
        totalTimeMinutes = fresh.totalTimeMinutes, photo = picture, communityAuthor = detail.listing.author.name,
        ingredients = fresh.ingredients.map { line ->
            val name = normalizeName(line.name)
            val old = parts[name]?.removeFirstOrNull()
            val link = old?.mappingLabel?.takeIf { it.isNotBlank() } ?: mappings[name]?.firstOrNull()?.mappingLabel
            line.copy(id = old?.id ?: newId(), mappingLabel = link.orEmpty())
        },
        steps = fresh.steps.map { step ->
            step.copy(id = directions[step.text.trim()]?.removeFirstOrNull()?.id ?: newId())
        }, updatedAt = System.currentTimeMillis())
}

// A null detail is an explicit "Not now". Neither the remote revision nor
// the local recipe may have changed during the confirmation and download.
internal fun KitchenStore.resolveUpdate(update: CopyUpdate, detail: PublishedRecipe?) = writableDatabase.transaction {
    val copy = update.copy
    if (update.kitchen != scopeId ||
        communityCopies()[copy.origin to copy.remote] != copy ||
        update.latest <= maxOf(copy.revision, copy.dismissed)) throw SQLException("Stale community update")
    val values = ContentValues()
    if (detail == null) {
        values.put("dismissed", update.latest)
    } else {
        if (detail.origin != copy.origin || detail.listing.id != copy.remote ||
            detail.listing.revision < update.latest ||
            (copy.author.isNotEmpty() && detail.listing.author.id != copy.author) ||
            update.recipe.id != copy.recipe || recipes().find { it.id == copy.recipe } != update.recipe)
            throw SQLException("Recipe changed")
        if (cookSession()?.let { it.recipeId == copy.recipe && it.added == null } == true)
            throw SQLException("Recipe is being cooked")
        val picture = detail.image?.let { photos.stage(it) } ?: update.recipe.photo.takeIf { detail.hasPhoto }
        val next = update.recipe.revised(detail, picture)
        if (RecipeCodec.encode(next).toByteArray().size > 1_000_000) throw SQLException("Recipe too large")
        photos.attach(picture)
        saveRecipe(next)
        values.put("revision", detail.listing.revision)
        values.put("dismissed", 0)
        values.put("author", detail.listing.author.id)
    }
    if (update("community_links", values, "origin=? AND remote=? AND recipe=?",
            arrayOf(copy.origin, copy.remote, copy.recipe)) != 1) throw SQLException("Missing saved recipe")
}

internal data class UpdateStatus(
    val kitchen: String = "", val origin: String = "", val latest: Map<String, Int> = emptyMap(),
    val checking: Boolean = false, val working: String? = null, val message: String? = null,
    val offers: List<ServerOffer> = emptyList(), val messageRecipe: String? = null
) {
    fun pending(state: KitchenState, config: CommunityConfig): List<CopyUpdate> {
        if (state.selected != kitchen || !config.accepted(origin)) return emptyList()
        if (offers.isNotEmpty()) {
            val hidden = config.hidden(false, origin)
            val recipes = state.recipes.associateBy { it.id }
            return offers.mapNotNull { offer ->
                if (offer.remote in hidden) return@mapNotNull null
                val recipe = recipes[state.serverRecipes[offer.recipeId]] ?: return@mapNotNull null
                val copy = CommunityCopy(origin, offer.remote, offer.saved, recipe.id)
                CopyUpdate(kitchen, copy, offer.latest, recipe, offer)
            }.sortedBy { it.recipe.title.lowercase() }
        }
        if (latest.isEmpty() || config.origin != origin) return emptyList()
        val blocked = config.hidden(true)
        val hidden = config.hidden(false)
        val recipes = state.recipes.associateBy { it.id }
        return latest.mapNotNull { (id, revision) ->
            val copy = state.copies[origin to id] ?: return@mapNotNull null
            val recipe = recipes[copy.recipe] ?: return@mapNotNull null
            if (revision <= maxOf(copy.revision, copy.dismissed) || id in hidden || copy.author in blocked) null
            else CopyUpdate(kitchen, copy, revision, recipe)
        }.sortedBy { it.recipe.title.lowercase() }
    }
}

// Runs on the ViewModel's main scope. Network work never holds the kitchen
// writer or delays opening an offline copy.
internal class CommunityUpdates(
    private val scope: CoroutineScope,
    private val config: CommunityConfig,
    private val state: () -> KitchenState,
    private val client: (String) -> CommunityClient,
    private val commit: (CopyUpdate, PublishedRecipe?, (Boolean) -> Unit) -> Unit
) : RecipeUpdates {
    private val status = MutableStateFlow(UpdateStatus())
    override val changes = status.asStateFlow()
    override fun refresh() = check(force = true)
    private var request: Job? = null
    private var lastCheck: Long? = null

    fun check(force: Boolean = false, now: Long = System.currentTimeMillis()) {
        val current = state()
        val origin = config.origin
        val selected = current.selected
        if (status.value.kitchen != selected || status.value.origin != origin) {
            request?.cancel()
            status.value = UpdateStatus(selected, origin)
            lastCheck = null
        }
        if (!config.accepted(origin) || status.value.checking || status.value.working != null) return
        val blocked = config.hidden(true)
        val hidden = config.hidden(false)
        val ids = current.copies.values.filter {
            it.origin == origin && it.remote !in hidden && it.author !in blocked
        }.map { it.remote }
        if (ids.isEmpty()) {
            status.value = UpdateStatus(selected, origin)
            lastCheck = null
            return
        }
        val previous = lastCheck
        if (!force && previous != null && now >= previous && now - previous < 900_000L) return
        lastCheck = now
        status.value = status.value.copy(checking = true, message = null)
        request = scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { client(origin).revisions(ids) }
                if (selected == state().selected && origin == config.origin)
                    status.value = UpdateStatus(selected, origin, latest)
                else stale()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                lastCheck = null
                status.value = status.value.copy(checking = false,
                    message = "Couldn’t check for updates. Your saved recipes are still available.")
            }
        }
    }

    private fun stale() {
        lastCheck = null
        status.value = UpdateStatus()
    }

    override fun resolve(update: CopyUpdate, replace: Boolean) {
        val before = status.value
        val current = state()
        if (before.working != null || before.checking) return
        if (current.busy || update !in before.pending(current, config)) {
            status.value = before.copy(message = "Your kitchen changed. Check for updates again.")
            return
        }
        if (replace && current.session?.let { it.recipeId == update.copy.recipe && it.added == null } == true) {
            status.value = before.copy(message = "Finish cooking this recipe before replacing it.")
            return
        }
        val working = before.copy(working = update.copy.recipe, message = null)
        status.value = working
        request = scope.launch {
            try {
                val detail = if (replace) withContext(Dispatchers.IO) {
                    client(before.origin).detail(update.copy.remote)
                } else null
                if (state().selected != before.kitchen || config.origin != before.origin) {
                    stale()
                    return@launch
                }
                if (update !in before.pending(state(), config) || state().busy ||
                    detail?.listing?.author?.id in config.hidden(true)) {
                    status.value = before.copy(message = "Your kitchen changed. Check for updates again.")
                    return@launch
                }
                commit(update, detail) { success ->
                    if (status.value === working) {
                        status.value = if (success) before.copy(message = null)
                            else before.copy(message = "Couldn’t change this saved copy. Check for updates again.")
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: FilteredPublication) {
                status.value = before.copy(message = "The Community content filter hid this update. Your saved copy is unchanged.")
            }
            catch (_: Exception) {
                status.value = before.copy(message = "Couldn’t load the update. Your saved copy is unchanged.")
            }
        }
    }
}
