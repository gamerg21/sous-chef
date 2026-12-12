package com.georgevina.souschef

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

internal data class KitchenRequest(val destination: KitchenLink, val recipeId: String? = null,
                                   val kitchen: String? = null) {
    companion object {
        const val SCOPE = "widget-kitchen"
        private val recipe = Regex("recipe/([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})")

        fun from(intent: Intent): KitchenRequest? {
            if (intent.action == ExpiryAlerts.OPEN) return KitchenRequest(KitchenLink.UseSoon)
            if (intent.action != Intent.ACTION_VIEW) return null
            val url = intent.dataString?.lowercase(Locale.ROOT)?.removeSuffix("/") ?: return null
            if (!url.startsWith("souschef://")) return null
            val path = url.removePrefix("souschef://")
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

    fun register(context: Context) {
        // The list contains no kitchen data. Check first so reopening the app
        // does not repeatedly replace pinned actions or exhaust the update quota.
        runCatching {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return
            val wanted = actions.take(manager.maxShortcutCountPerActivity)
            val current = manager.dynamicShortcuts.sortedBy { it.rank }
            if (current.map { it.id } == wanted.map { it.link.path }) return
            manager.setDynamicShortcuts(wanted.mapIndexed { rank, action ->
                val bitmap = createBitmap(144, 144)
                val canvas = Canvas(bitmap)
                canvas.drawColor(0xff006a47.toInt())
                requireNotNull(context.getDrawable(action.icon)).apply {
                    setBounds(38, 38, 106, 106)
                    draw(canvas)
                }
                ShortcutInfo.Builder(context, action.link.path).setShortLabel(action.label).setRank(rank)
                    .setIcon(Icon.createWithAdaptiveBitmap(bitmap)).setIntent(action.link.intent(context)).build()
            })
        }
    }
}
