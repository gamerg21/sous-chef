package com.georgevina.souschef

import android.content.ClipData
import android.content.Intent
import androidx.core.net.toUri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KitchenInvitationTest {
    private val code = "Join_4-mE"
    private val branded = "https://souschefkitchen.app/join#$code"
    private val apple = "https://www.icloud.com/share/$code"

    private fun receive(intent: Intent, expected: String?) {
        var calls = 0
        assertTrue(KitchenInvitation.receive(intent, intent.recipeInput()) {
            calls++
            assertEquals(expected, it?.code)
            assertFalse(it.toString().contains(code))
        })
        assertEquals(1, calls)
    }

    @Test fun acceptsSingleLinksAndIosMessageWithoutEchoingTheCode() {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
        for (url in listOf(branded, apple, branded.replace("#", "/#"))) {
            receive(share.putExtra(Intent.EXTRA_TEXT, url), code)
            receive(share.putExtra(Intent.EXTRA_TEXT, "Join “Our kitchen” in Sous Chef. Open this on your Mac: $url"), code)
        }
        receive(Intent(Intent.ACTION_VIEW, branded.toUri()), code)
        receive(Intent(Intent.ACTION_SEND).setType("text/uri-list").apply {
            clipData = ClipData.newRawUri("Invitation", apple.toUri())
        }, code)
        assertFalse(KitchenInvitation.receive(Intent(Intent.ACTION_VIEW, apple.toUri()), null) { fail() })
        assertFalse(KitchenInvitation.receive(share, "Recipe https://example.org/meals") { fail() })
    }

    @Test fun refusesLookalikesMultipleLinksAndMalformedInvitations() {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
        for (value in listOf("$branded?x", "$branded/path", "$branded#again", "$apple $branded", "$apple\nMore",
            "https://invalid.test/?url=$apple", "http://souschefkitchen.app/join#$code",
            branded.replace(code, "a".repeat(129)), branded.replace(code, "1234567"), branded.replace(code, "%61$code"))) {
            receive(share.putExtra(Intent.EXTRA_TEXT, value), null)
        }
        for (url in listOf(branded.replace(".app", ".app.evil"), branded.replace(".app", ".app:443"),
            branded.replace("https://", "https://x@"), branded.replace("#", "?"), apple.replace("www.", "")))
            assertNull(KitchenInvitation.parse(url))
    }
}
