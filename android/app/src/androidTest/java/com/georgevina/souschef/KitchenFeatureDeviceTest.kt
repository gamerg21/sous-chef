package com.georgevina.souschef

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
class KitchenFeatureDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val activity get() = ComponentName(app, MainActivity::class.java)

    @Test fun installedCommunityRecipeOpensAndSavesAnIsolatedOfflineCopy() = kotlinx.coroutines.runBlocking {
        val id = "Pie_42-X"
        fun view(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName)
        fun matches(intent: Intent) = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val intent = view("https://souschefkitchen.app/r/$id/?source=fixture")
        assertEquals(activity.className, matches(intent).single().activityInfo.name)
        for (url in listOf("http://souschefkitchen.app/r/a", "https://souschefkitchen.app.invalid/r/a",
            "https://souschefkitchen.app/recipe/a", "https://souschefkitchen.app/R/a"))
            assertTrue(matches(view(url)).isEmpty())
        var incoming: String? = null
        assertTrue(CommunityLink.receive(intent, null) { incoming = it })
        assertEquals(id, incoming)
        val client = CommunityClient(COMMUNITY, app.cacheDir) { url ->
            assertEquals("/api/v2/recipes/$id", url.encodedPath)
            assertEquals(setOf("photo"), url.queryParameterNames)
            org.json.JSONObject("""{"id":"$id","revision":1,"title":"Pear pie","author":{"id":"ada","name":"Ada"},
                "snapshot":{"title":"Pear pie","version":1,"ingredients":[{"name":"Pears"}],
                "steps":[{"text":"Bake."}]}}""")
        }
        val detail = client.detail(requireNotNull(incoming))
        val key = HouseholdKey(newId(), newId(), "SousChefAndroidTest", true, "development")
        check(!app.getDatabasePath(key.database).exists())
        try {
            val saved = KitchenStore(app, key).use { it.copyPublication(detail) }
            KitchenStore(app, key).use { db ->
                assertEquals(saved, db.communityCopies()[COMMUNITY to id]?.recipe)
                assertEquals(saved, db.copyPublication(detail))
                assertEquals("Pear pie", db.recipes().single().title)
                assertNull(db.nextImport())
            }
        } finally {
            app.deleteDatabase(key.database)
        }
        Unit
    }

    @Test fun chromeReturnOnlyResumesTheInstalledAppAndCarriesNoKitchenAction() {
        val url = "intent://household/return#Intent;scheme=souschef;package=${app.packageName};end"
        val link = Intent.parseUri(url, Intent.URI_INTENT_SCHEME).addCategory(Intent.CATEGORY_BROWSABLE)
        fun matching(intent: Intent) = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals("souschef://household/return", link.dataString)
        assertEquals(app.packageName, link.`package`)
        assertNull(link.extras)
        assertEquals(activity.className, matching(link).single().activityInfo.targetActivity)
        assertNull(KitchenRequest.from(link))
        assertNull(AppleCommunity.callback(link))
        for (other in listOf("souschef://household", "souschef://household/other",
            "souschef://household/return/sub", "https://household/return", "souschef://other/return")) {
            assertTrue(matching(Intent(link).setData(Uri.parse(other))).isEmpty())
        }
    }

    @Test fun installedInvitationFilterTargetsOnlyTheBrandedJoinPaths() {
        val pm = app.packageManager
        fun matching(url: String) = pm.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(app.packageName), PackageManager.MATCH_DEFAULT_ONLY)
        for (path in listOf("join", "join/")) {
            val info = matching("https://souschefkitchen.app/$path#Fixture_invite").single().activityInfo
            assertEquals(activity.className, info.targetActivity)
            assertTrue(info.enabled)
        }
        for (url in listOf("https://souschefkitchen.app/", "https://souschefkitchen.app/join/other",
            "http://souschefkitchen.app/join", "https://www.icloud.com/share/Fixture_invite",
            "https://souschefkitchen.app.invalid/join#Fixture_invite")) assertTrue(matching(url).isEmpty())
    }

    @Test fun installedInventoryResolvesEachFeatureAndSearchInThisVariant() {
        val pm = app.packageManager
        val info = pm.getActivityInfo(activity, PackageManager.GET_META_DATA)
        val ns = "http://schemas.android.com/apk/res/android"
        val features = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val actions = mutableListOf<String>()
        val parameters = mutableMapOf<String, String>()
        var capability = ""
        requireNotNull(info.loadXmlMetaData(pm, "android.app.shortcuts")).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                fun attr(key: String) = requireNotNull(xml.getAttributeValue(ns, key))
                when (xml.name) {
                    "capability" -> capability = attr("name")
                    "intent" -> {
                        assertEquals(app.packageName, attr("targetPackage"))
                        assertEquals(activity.className, attr("targetClass"))
                        actions.add(attr("action"))
                    }
                    "parameter" -> {
                        parameters[capability] = attr("name") + "/" + attr("key")
                    }
                    "shortcut" -> assertTrue(features.add(attr("shortcutId")))
                    "capability-binding" -> assertEquals("actions.intent.OPEN_APP_FEATURE", attr("key"))
                    "parameter-binding" -> {
                        assertEquals("feature", attr("key"))
                        val labels = app.resources.getStringArray(xml.getAttributeResourceValue(ns, "value", 0))
                        assertTrue(labels.isNotEmpty())
                        for (label in labels) assertTrue(label.isNotBlank() && names.add(label.lowercase()))
                    }
                }
            }
        }
        assertEquals(mapOf("actions.intent.OPEN_APP_FEATURE" to "feature/feature",
            "actions.intent.GET_THING" to "thing.name/query"), parameters)
        assertEquals(listOf(KitchenRequest.OPEN_FEATURE, KitchenRequest.OPEN_FEATURE, Intent.ACTION_SEARCH), actions)
        assertEquals(KitchenFeature.entries.map { it.name }.toSet(), features)
        for (id in features) {
            val intent = Intent(actions.first()).setComponent(activity).putExtra("feature", id)
            assertEquals(activity, intent.resolveActivity(pm))
            val request = requireNotNull(KitchenRequest.from(intent))
            val feature = requireNotNull(request.feature)
            assertEquals(id, feature.name)
            // Construct the launcher request without changing the user's Home screen.
            val pin = KitchenShortcuts.shortcut(app, feature)
            assertTrue(names.contains(pin.shortLabel.toString().lowercase()))
            val launch = requireNotNull(pin.intent)
            assertEquals(activity, launch.component)
            assertEquals(setOf("feature"), launch.extras?.keySet())
            assertEquals(request, KitchenRequest.from(launch))
            val link = Intent(Intent.ACTION_VIEW, Uri.parse("souschef://assistant/${feature.path}"))
                .setPackage(app.packageName)
            assertEquals(activity, link.resolveActivity(pm))
            assertEquals(request, KitchenRequest.from(link))
        }
        val search = Intent(actions.last()).setComponent(activity).putExtra("query", "Fixture pears")
        assertEquals(KitchenFeature.FIND_RECIPE.request("Fixture pears"), KitchenRequest.from(search))
    }

    @Test fun offlineRecipeEditKeepsThePausedStepAndLinkedMealAcrossReopen() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val flour = Ingredient("Flour", 1.0, "cup", "sifted", "Bread flour")
        val salt = Ingredient("Salt")
        val old = Recipe(title = "Test dough", tags = listOf("Family, quick"), ingredients = listOf(flour, salt),
            steps = listOf(RecipeStep("Mix"), RecipeStep("Rest"), RecipeStep("Bake")))
        val meal = PlannedMeal(old.id, java.time.LocalDate.now())
        val timer = CookTimer("Proof", 300, customStep = 1)
        val paused = CookSession(old.id, 1.0, page = 2, showing = false, gathered = setOf(flour.id, salt.id),
            mealId = meal.id, timers = listOf(timer))
        val edited = old.copy(ingredients = listOf(flour), steps = old.steps.relocate(1, 0),
            tags = old.tags.withNewTags("bread, Bread"))
        try {
            KitchenStore(app, key).use { db ->
                db.saveRecipeEdit(null, old)
                db.saveMeal(meal)
                db.updateSession(paused)
                db.saveRecipeEdit(old, edited)
                assertThrows(StalePlan::class.java) { db.saveRecipeEdit(old, old.copy(title = "Out of date")) }
            }
            KitchenStore(app, key).use { db ->
                val result = db.recipes().single()
                assertEquals(edited, result)
                assertEquals(listOf("Family, quick", "bread"), result.tags)
                assertEquals(edited, CloudRecords.toRecipe(CloudRecords.fromWire(CloudRecords.recipe(result).wire())))
                assertEquals(meal, db.meals().single())
                assertEquals(paused.copy(page = 1, gathered = setOf(flour.id), timers = listOf(timer.copy(customStep = 0))),
                    db.cookSession())
                assertEquals(2, CloudSync(db, Placement(app.assets)).pending())
                db.removeRecipe(result.id)
                assertThrows(StalePlan::class.java) { db.saveRecipeEdit(result, old) }
                assertTrue(db.recipes().isEmpty())
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun scaledRecipeKeepsItsShortagesAndResumePointAcrossOfflineReopen() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val rules = Placement(app.assets)
        val dish = Recipe(title = "Test soup", servings = 4, ingredients = listOf(
            Ingredient("White beans", 400.0, "g"), Ingredient("Olive oil", 2.0, "tbsp")),
            steps = listOf(RecipeStep("Stir together.")))
        val beans = Food(name = "White beans", quantity = 450.toBigDecimal(), unit = "g")
        val scale = 5.0 / 4
        try {
            KitchenStore(app, key).use { db ->
                db.saveRecipe(dish)
                db.save(beans)
                val plan = db.planner.plan(dish.ingredients, db.items(), scale)
                assertEquals(listOf(50.0, 2.5), plan.missing.map { it.quantity })
                assertEquals(2, db.applyPlan(dish, scale, plan, false, true, rules))
                assertEquals(0, db.applyPlan(dish, scale, plan, false, true, rules))
                assertEquals(450, db.items().single { !it.shopping }.quantity.toInt())
                db.updateSession(CookSession(dish.id, scale, page = 1, showing = false,
                    gathered = setOf(dish.ingredients.first().id)))
            }
            KitchenStore(app, key).use { db ->
                val saved = requireNotNull(db.cookSession())
                assertFalse(saved.showing)
                assertEquals(scale, saved.scale, 0.0)
                assertEquals(1, saved.page)
                assertEquals(setOf(dish.ingredients.first().id), saved.gathered)
                db.updateSession(saved.copy(showing = true, page = 2))
                val plan = db.planner.plan(dish.ingredients, db.items(), saved.scale)
                assertEquals(0, db.applyPlan(dish, scale, plan, true, true, rules, keepResult = true))
                assertThrows(StalePlan::class.java) {
                    db.applyPlan(dish, scale, plan, true, true, rules, keepResult = true)
                }
            }
            KitchenStore(app, key).use { db ->
                assertEquals(0, db.cookSession()?.added)
                assertNotNull(db.recipes().single().lastCookedAt)
                assertTrue(db.items().all { it.shopping && it.recipeId == dish.id })
                assertEquals(2, db.items().size)
                assertEquals(50, db.items().single { it.name == beans.name }.quantity.toInt())
                assertEquals(2.5, db.items().single { it.name == "Olive oil" }.quantity.toDouble(), 0.0)
                assertEquals(3, CloudSync(db, rules).pending())
            }
        } finally { app.deleteDatabase(key.database) }
    }

    @Test fun offlineLocationAndShoppingActionsUseOnlyTheDisposableCache() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val old = Food(name = "Fixture berries", place = Place.Freezer)
        val fresh = Food(name = "Fixture greens", place = Place.Fridge)
        val buy = Food(name = "Fixture oats", shopping = true)
        fun route(id: String) = requireNotNull(KitchenRequest.from(
            Intent(KitchenRequest.OPEN_FEATURE).setComponent(activity).putExtra("feature", id))?.feature)
        try {
            KitchenStore(app, key).use { db ->
                listOf(old, fresh, buy).forEach { db.save(it) }
            }
            KitchenStore(app, key).use { db ->
                val state = KitchenState(items = db.items(), placement = Placement(app.assets), selected = db.scopeId)
                val fridge = route("FRIDGE")
                assertEquals(KitchenAction.Stock, fridge.action)
                assertEquals(listOf(fresh.id), state.onHand(fridge.place).map { it.id })
                assertEquals(listOf(old.id), state.onHand(route("FREEZER").place).map { it.id })
                assertEquals(KitchenAction.List, route("SHOPPING_LIST").action)
                assertEquals(listOf(buy.id), ShoppingList(state.items).open.map { it.id })
                val review = state.reviewAction(requireNotNull(route("CHECK_OFF").action), buy.name, java.time.LocalDate.now())
                assertEquals(buy.id, requireNotNull(review).checks.single().id)
                assertEquals(state.items, db.items())
            }
        } finally { app.deleteDatabase(key.database) }
    }
}
