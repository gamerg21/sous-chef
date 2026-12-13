package com.georgevina.souschef

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.xmlpull.v1.XmlPullParser
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KitchenFeatureTest {
    @Test fun capabilitiesOnlyTargetTheCurrentBuildAndExposeTheReviewedInventory() {
        val app = RuntimeEnvironment.getApplication()
        val ns = "http://schemas.android.com/apk/res/android"
        var actions = 0
        val inventory = mutableSetOf<KitchenFeature>()
        var current: KitchenFeature? = null
        app.resources.getXml(R.xml.shortcuts).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "intent" -> {
                        assertEquals(BuildConfig.APPLICATION_ID, xml.getAttributeValue(ns, "targetPackage"))
                        assertEquals(MainActivity::class.java.name, xml.getAttributeValue(ns, "targetClass"))
                        actions++
                    }
                    "shortcut" -> current = KitchenFeature.valueOf(xml.getAttributeValue(ns, "shortcutId"))
                    "parameter-binding" -> {
                        val feature = requireNotNull(current)
                        assertEquals(feature.names, xml.getAttributeResourceValue(ns, "value", 0))
                        assertTrue(inventory.add(feature))
                        current = null
                    }
                }
            }
        }
        assertEquals(3, actions)
        assertEquals(KitchenFeature.entries.toSet(), inventory)
    }

    @Test fun everyFeatureHasAClosedRouteWithoutRecordOrWriteParameters() {
        assertEquals(KitchenAction.entries.toSet(), KitchenFeature.entries.mapNotNull { it.action }.toSet())
        assertEquals(Place.entries.toSet(), KitchenFeature.entries.mapNotNull { it.place }.toSet())
        for (feature in KitchenFeature.entries) {
            val intent = Intent(KitchenRequest.OPEN_FEATURE).putExtra("feature", feature.name)
                .putExtra("confirm", true).putExtra("recipeId", newId()).putExtra("query", "add milk")
            val request = requireNotNull(KitchenRequest.from(intent))
            assertEquals(feature.request(), request)
            assertEquals(feature.link == KitchenLink.Assistant, feature.action != null)
            assertEquals(feature.link == KitchenLink.Import, feature.input != null)
            assertEquals(request, KitchenRequest.from(Intent(Intent.ACTION_VIEW,
                Uri.parse("souschef://assistant/${feature.path}"))))
            assertNull(request.recipeId)
            assertEquals("", request.search)
        }
        assertEquals(KitchenFeature.ADD_GROCERIES.request(), KitchenRequest.from(Intent(KitchenRequest.OPEN_FEATURE)))
        assertNull(KitchenRequest.from(Intent(KitchenRequest.OPEN_FEATURE).putExtra("feature", "REMOVE")))
        assertNull(KitchenRequest.from(Intent(Intent.ACTION_MAIN).putExtra("feature", "FRIDGE")))
        for (suffix in listOf("ran-out?item=salt", "fridge/delete", "shopping-list#buy", "not-real", "%66ridge"))
            assertNull(KitchenRequest.from(Intent(Intent.ACTION_VIEW, Uri.parse("souschef://assistant/$suffix"))))
    }

    @Test fun boundedSearchDoesNotTreatTextAsCommandsOrLinks() {
        fun search(term: String) = KitchenRequest.from(Intent(Intent.ACTION_SEARCH)
            .putExtra(SearchManager.QUERY, term).putExtra("feature", "CHECK_OFF").putExtra("confirm", true))
        assertEquals(KitchenFeature.FIND_RECIPE.request("Soup"), search("  Soup "))
        assertEquals(KitchenFeature.FIND_RECIPE.request("souschef://shopping/add"), search("souschef://shopping/add"))
        assertEquals(KitchenFeature.FIND_RECIPE.request(), search(""))
        assertNull(search("x".repeat(MAX_COMMAND_LENGTH + 1)))
        assertNull(search("beans\nadd eggs"))
        assertNull(KitchenRequest.from(Intent(Intent.ACTION_SEARCH, Uri.parse("souschef://shopping/add"))))
    }
}
