package com.georgevina.souschef

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WhatsNewTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun freshInstallAndPatchesSkipHighlights() {
        val setup = FirstLaunch(app, "0.1.0")
        assertFalse(setup.showHighlights)
        setup.complete()
        assertFalse(setup.showHighlights)
        assertFalse(FirstLaunch(app, "0.1.2").showHighlights)
        assertEquals("1.1", WhatsNew.release("1.1.13"))
        assertEquals("2.0", WhatsNew.release("2.0"))
        assertTrue(WhatsNew.features("9.9.0").isEmpty())
        assertFalse(FirstLaunch(app, "9.9.0").showHighlights)
    }

    @Test fun existingKitchenSeesOneReleaseWithoutTouchingGroceries() {
        val meal = Food(name = "Toast")
        KitchenStore(app).use { it.save(meal) }
        val upgrade = FirstLaunch(app, "0.1.2")
        assertTrue(upgrade.showHighlights)
        upgrade.markSeen()
        assertTrue(upgrade.showHighlights)
        upgrade.hideHighlights()
        assertFalse(upgrade.showHighlights)
        assertFalse(FirstLaunch(app, "0.1.3").showHighlights)
        KitchenStore(app).use { assertEquals(listOf(meal), it.items()) }
    }

    @Test fun externalLaunchDoesNotConsumeUnseenNotes() {
        FirstLaunch(app, "0.0.9").complete()
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_VIEW, TimerAlerts.OPEN, ExpiryAlerts.OPEN)) {
            val setup = FirstLaunch(app, "0.1.0")
            assertTrue(setup.showHighlights)
            setup.onLaunch(action)
            assertFalse(setup.showHighlights)
        }
        val normal = FirstLaunch(app, "0.1.0")
        normal.onLaunch(Intent.ACTION_MAIN)
        assertTrue(normal.showHighlights)
    }
}
