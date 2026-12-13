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
class CommunityLinkTest {
    private val host = "souschefkitchen.app"
    private val id = "Pie_42-X"
    private val link = "https://$host/r/$id"

    @Test fun matchesBrandedRecipePagesAndPreservesCase() {
        assertEquals(link, CommunityLink.url(id))
        for (url in listOf(link, "$link/", "$link?utm_source=share#start",
            "https://SousChefKitchen.app:443/r/%50ie_42-X/")) assertEquals(id, CommunityLink.parse(url))
        assertNull(CommunityLink.url("a/b"))
        assertNull(CommunityLink.url("a".repeat(257)))
    }

    @Test fun rejectsWrongAuthoritiesSegmentsAndInvalidApiIds() {
        for (url in listOf("http://$host/r/a", "https://$host.evil.test/r/a", "https://www.$host/r/a",
            "https://user@$host/r/a", "https://@$host/r/a", "https://$host:444/r/a",
            "https://$host/R/a", "https://$host/x/r/a", "https://$host/recipes/a", "https://$host/join#test",
            "souschef://r/a", "https://$host/r")) assertNull(url, CommunityLink.parse(url))
        for (part in listOf("", "a/b", "a//", ".", "..", "a%2Fb", "a%2f", "%2E", "a%252Fb", "a%00b",
            "a%20b", "a%5Cb", "a# bad", "%", "a".repeat(257))) assertNull(part, CommunityLink.parse("https://$host/r/$part"))
    }

    @Test fun acceptsViewAndTextOrUriSharesWithoutStealingNormalImports() {
        fun check(intent: Intent, expected: String?) {
            var called = false
            assertTrue(CommunityLink.receive(intent, intent.recipeInput()) { called = true; assertEquals(expected, it) })
            assertTrue(called)
        }
        check(Intent(Intent.ACTION_VIEW, link.toUri()), id)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
        check(share.putExtra(Intent.EXTRA_TEXT, "Pear pie\n$link"), id)
        check(Intent(Intent.ACTION_SEND).setType("text/uri-list").apply {
            clipData = ClipData.newRawUri("Pie", link.toUri())
        }, id)
        for (value in listOf("$link $link", "$link bad", "$link/extra", "https://other.test/?next=$link",
            "http://$host/r/a", "https://user@$host/r/a", "https://$host:444/r/a"))
            check(share.putExtra(Intent.EXTRA_TEXT, value), null)
        for (value in listOf("https://cook.example/recipe", "Pear pie\n2 pears", "https://$host/join#fixture"))
            assertFalse(CommunityLink.receive(share, value) { fail() })
        assertFalse(CommunityLink.receive(share.setType("application/ld+json"), """{"url":"$link"}""") { fail() })
    }

    @Test fun duplicateDeliveryIgnoresOnlySameRecipeAndKitchenForTwoSeconds() {
        val delivery = CommunityDelivery()
        val request = KitchenRequest(KitchenLink.Community, kitchen = "local", publication = id)
        assertTrue(delivery.accept(request, 0))
        assertFalse(delivery.accept(request, 1999))
        assertTrue(delivery.accept(request, 2000))
        assertTrue(delivery.accept(request.copy(kitchen = "other"), 2001))
        assertTrue(delivery.accept(request.copy(kitchen = "other", publication = "other"), 2002))
    }
}
