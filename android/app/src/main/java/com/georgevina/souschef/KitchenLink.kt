package com.georgevina.souschef

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import android.graphics.drawable.Icon
import android.net.Uri
import androidx.core.net.toUri
import java.util.Locale

internal enum class KitchenLink(val path: String) {
    Pantry("pantry"), Recipes("recipes"), Cook("cook"), Shopping("shopping"), Community("community"),
    UseSoon("pantry/use-soon"), UseItUp("cook/use-it-up"), Plan("plan"), Cooking("cook/now"),
    Assistant("assistant"), Recipe("recipe"), AddShopping("shopping/add"), Import("recipes/import");

    fun intent(context: Context, recipe: String? = null): Intent {
        require((this == Recipe) == (recipe != null))
        val address = "souschef://$path".toUri()
        return Intent(Intent.ACTION_VIEW, if (recipe == null) address else Uri.withAppendedPath(address, recipe),
            context, MainActivity::class.java)
    }
}

// IDs are the fixed OPEN_APP_FEATURE inventory in xml/shortcuts.xml.
// Requests can select a screen. They cannot supply a record or authorize a write.
internal enum class KitchenFeature(
    val names: Int,
    val action: KitchenAction? = null,
    val place: Place? = null,
    val link: KitchenLink = KitchenLink.Assistant,
    val input: RecipeInput? = null,
) {
    ADD_GROCERIES(R.array.feature_add_groceries, KitchenAction.Add),
    CHECK_OFF(R.array.feature_check_off, KitchenAction.Check),
    RAN_OUT(R.array.feature_ran_out, KitchenAction.Empty),
    SHOPPING_LIST(R.array.feature_shopping_list, KitchenAction.List),
    ON_HAND(R.array.feature_on_hand, KitchenAction.Stock),
    PANTRY(R.array.feature_pantry, KitchenAction.Stock, Place.Pantry),
    FRIDGE(R.array.feature_fridge, KitchenAction.Stock, Place.Fridge),
    FREEZER(R.array.feature_freezer, KitchenAction.Stock, Place.Freezer),
    EXPIRING(R.array.feature_expiring, KitchenAction.Soon),
    SUGGEST(R.array.feature_suggest, KitchenAction.Suggest),
    FIND_RECIPE(R.array.feature_find_recipe, KitchenAction.Find),
    RECIPE_IDEAS(R.array.feature_recipe_ideas, link = KitchenLink.Import, input = RecipeInput.Ideas),
    IMPORT_LINK(R.array.feature_import_link, link = KitchenLink.Import, input = RecipeInput.Link),
    IMPORT_TEXT(R.array.feature_import_text, link = KitchenLink.Import, input = RecipeInput.Text),
    PLAN(R.array.feature_plan, link = KitchenLink.Plan),
    USE_IT_UP(R.array.feature_use_it_up, link = KitchenLink.UseItUp),
    COOK_NOW(R.array.feature_cook_now, link = KitchenLink.Cooking);

    val icon get() = when (this) {
        ADD_GROCERIES, CHECK_OFF, SHOPPING_LIST -> R.drawable.shopping
        FRIDGE -> R.drawable.widget_fridge
        FREEZER -> R.drawable.widget_freezer
        ON_HAND, PANTRY, RAN_OUT -> R.drawable.pantry
        EXPIRING, COOK_NOW -> R.drawable.timer
        IMPORT_LINK, IMPORT_TEXT, FIND_RECIPE -> R.drawable.recipes
        SUGGEST, RECIPE_IDEAS, USE_IT_UP, PLAN -> R.drawable.cook
    }

    val path get() = name.lowercase(Locale.ROOT).replace('_', '-')
    fun request(query: String = "") = KitchenRequest(link, feature = this, search = query)
}

internal data class KitchenRequest(val destination: KitchenLink, val recipeId: String? = null,
                                   val kitchen: String? = null, val feature: KitchenFeature? = null,
                                   val search: String = "", val publication: String? = null) {
    companion object {
        const val OPEN_FEATURE = "com.georgevina.souschef.OPEN_FEATURE"
        const val SCOPE = "widget-kitchen"
        private val recipe = Regex("recipe/([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})")

        fun from(intent: Intent): KitchenRequest? {
            if (intent.action == ExpiryAlerts.OPEN) return KitchenRequest(KitchenLink.UseSoon)
            if (intent.action == OPEN_FEATURE || intent.action == Intent.ACTION_SEARCH) {
                if (intent.data != null) return null
                if (intent.action == OPEN_FEATURE) {
                    if (!intent.hasExtra("feature")) return KitchenFeature.ADD_GROCERIES.request()
                    val id = intent.getStringExtra("feature")
                    return KitchenFeature.entries.firstOrNull { it.name == id }?.request()
                }
                val query = intent.getStringExtra(SearchManager.QUERY).orEmpty()
                if (query.length > MAX_COMMAND_LENGTH || query.any { it.isISOControl() }) return null
                return KitchenFeature.FIND_RECIPE.request(query.trim())
            }
            if (intent.action != Intent.ACTION_VIEW) return null
            val url = intent.dataString?.lowercase(Locale.ROOT)?.removeSuffix("/") ?: return null
            if (!url.startsWith("souschef://")) return null
            val path = url.removePrefix("souschef://")
            if (path.startsWith("assistant/")) {
                val slug = path.removePrefix("assistant/")
                return KitchenFeature.entries.firstOrNull { it.path == slug }?.request()
            }
            val id = recipe.matchEntire(path)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
            val link = if (id != null) KitchenLink.Recipe else KitchenLink.entries.singleOrNull {
                it != KitchenLink.Recipe && it.path == path
            } ?: return null
            return KitchenRequest(link, id, intent.getStringExtra(SCOPE))
        }
    }
}

internal object KitchenShortcuts {
    private data class Action(val link: KitchenLink, val label: String, val icon: Int)
    private val actions = listOf(
        Action(KitchenLink.AddShopping, "Add groceries", R.drawable.shopping),
        Action(KitchenLink.UseSoon, "Use soon", R.drawable.timer),
        Action(KitchenLink.UseItUp, "Use it up", R.drawable.cook),
        Action(KitchenLink.Import, "Import recipe", R.drawable.recipes)
    )

    private fun icon(context: Context, drawable: Int): Icon {
        val bitmap = createBitmap(144, 144)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff006a47.toInt())
        requireNotNull(context.getDrawable(drawable)).apply {
            setBounds(38, 38, 106, 106)
            draw(canvas)
        }
        return Icon.createWithAdaptiveBitmap(bitmap)
    }

    // Pinned actions follow the selection when tapped. Neither the label
    // nor the explicit intent stores a kitchen identifier or a search.
    fun shortcut(context: Context, feature: KitchenFeature): ShortcutInfo {
        val intent = Intent(KitchenRequest.OPEN_FEATURE, null, context, MainActivity::class.java)
            .putExtra("feature", feature.name)
        return ShortcutInfo.Builder(context, "assistant/${feature.path}")
            .setShortLabel(context.resources.getStringArray(feature.names).first())
            .setIntent(intent).setIcon(icon(context, feature.icon)).build()
    }

    fun canPin(context: Context) = runCatching {
        context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true
    }.getOrDefault(false)

    fun pin(context: Context, feature: KitchenFeature) = runCatching {
        val manager = context.getSystemService(ShortcutManager::class.java)
        manager != null && manager.isRequestPinShortcutSupported &&
            manager.requestPinShortcut(shortcut(context, feature), null)
    }.getOrDefault(false)

    fun register(context: Context) {
        // The list contains no kitchen data. Check first so reopening the app
        // does not repeatedly replace pinned actions or exhaust the update quota.
        runCatching {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return
            val wanted = actions.take(manager.maxShortcutCountPerActivity)
            val current = manager.dynamicShortcuts.sortedBy { it.rank }
            if (current.map { it.id } == wanted.map { it.link.path }) return
            manager.setDynamicShortcuts(wanted.mapIndexed { rank, action ->
                ShortcutInfo.Builder(context, action.link.path).setShortLabel(action.label).setRank(rank)
                    .setIcon(icon(context, action.icon)).setIntent(action.link.intent(context)).build()
            })
        }
    }
}
