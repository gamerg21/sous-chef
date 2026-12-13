package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommunitySettingsDeviceTest {
    @Test fun reopeningFiltersAndChangingServicesKeepsIdenticalRecipeAndCookIdsSeparate() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = "fixture-${newId()}"
        val other = "https://other.example.org"
        try {
            val first = CommunityConfig(app, preferences)
            first.hide(false, "same", "Fixture soup")
            first.hide(true, "author", "Fixture cook")
            first.select(other)
            first.hide(false, "same", "Other recipe")
            first.hide(true, "author", "Other cook")
            val restored = CommunityConfig(app, preferences)
            assertEquals(other, restored.origin)
            assertEquals("Fixture soup", restored.hidden(false, COMMUNITY)["same"])
            assertEquals("Fixture cook", restored.hidden(true, COMMUNITY)["author"])
            restored.hide(true, "author", null, COMMUNITY)
            restored.hide(false, "same", null, COMMUNITY)
            assertEquals(mapOf("same" to "Other recipe"), restored.hidden(false))
            assertEquals(mapOf("author" to "Other cook"), restored.hidden(true))
            restored.select(COMMUNITY)
            assertTrue(first.hidden(true).isEmpty())
            assertTrue(first.hidden(false).isEmpty())
        } finally {
            app.deleteSharedPreferences(preferences)
        }
    }
}
