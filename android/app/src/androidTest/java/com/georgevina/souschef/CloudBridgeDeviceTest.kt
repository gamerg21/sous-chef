package com.georgevina.souschef

import android.app.Application
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// Opt in only with the matching loopback browser fixture. The socket replaces
// Custom Tabs delivery, never the app's message codec, gateway or database.
@RunWith(AndroidJUnit4::class)
class CloudBridgeDeviceTest {
    private val key = HouseholdKey("test-guest", "test-owner", TEST_ZONE, true, "development")

    private fun exchange(port: Int, first: Boolean = false, interrupted: Boolean = false,
                         review: HouseholdReview? = null, cancel: Boolean = false, run: (CloudGateway) -> Unit) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 5000)
            socket.soTimeout = 30000
            val input = socket.getInputStream().bufferedReader()
            val output = socket.getOutputStream().bufferedWriter()
            fun send(line: String) {
                output.write(line)
                output.newLine()
                output.flush()
            }
            val wire = TabMessages(::send)
            val invite = if (first) requireNotNull(
                KitchenInvitation.parse("https://souschefkitchen.app/join#native_test_link")
            ) else null
            val session = TabExchange(CloudSite.Development, if (first) null else key, wire, invitation = invite)
            val worker = Executors.newSingleThreadExecutor()
            try {
                send(session.startMessage())
                val reader = worker.submit {
                    try {
                        while (true) {
                            val frame = input.readLine() ?: error("Browser closed early")
                            if (frame == "complete") break
                            wire.accept(frame)
                        }
                    } finally {
                        wire.fail("CHANNEL_CLOSED")
                    }
                }
                val gateway = session.open()
                assertEquals(key, gateway.key)
                if (cancel) session.cancel()
                run(gateway)
                if (review != null) session.finishReview(review) else session.finish(!interrupted)
                send("finished")
                reader.get(30, TimeUnit.SECONDS)
            } finally {
                session.close()
                worker.shutdownNow()
            }
        }
    }

    @Test fun guestJoinsEditsOfflineRecoversAtomicWriteAndRestoresPhoto() {
        val port = InstrumentationRegistry.getArguments().getString("cloudBridgePort")
        assumeTrue("Requires the paired browser fixture", port != null)
        val endpoint = requireNotNull(port).toInt().also { require(it in 1024..65535) }
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val rules = Placement(app.assets)
        val random = Random(42)
        val pixels = IntArray(400 * 400) { random.nextInt() or 0xff000000.toInt() }
        val bitmap = Bitmap.createBitmap(pixels, 400, 400, Bitmap.Config.ARGB_8888)
        var bytes = try { PhotoCodec.encode(bitmap) } finally { bitmap.recycle() }
        assertTrue(bytes.size > 32768)
        var recipe = Recipe(title = "Café 🍚", photo = photoDigest(bytes),
            ingredients = listOf(Ingredient("Rice", 50.0, "g", mappingLabel = "Rice")),
            steps = listOf(RecipeStep("Mix.")))

        fun verify(db: KitchenStore, expected: String) {
            val rice = db.items().single { it.name == "Rice" }
            assertEquals(expected, rice.amount)
            assertEquals("Owner edit", rice.note)
            val oats = db.items().single { it.shopping }
            assertTrue(oats.checked)
            assertEquals("Steel cut", oats.note)
            assertEquals(recipe, db.recipes().single())
            assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
            val sync = CloudSync(db, rules)
            assertFalse(sync.awaitingReceipt())
            assertEquals(0, sync.pending())
        }

        // The fixed synthetic account lives only under a randomized cache root.
        fun isolated() = FixtureApplication(app, key.copy(owner = newId()))
        isolated().use { fixture ->
            exchange(endpoint, first = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    assertEquals(0, CloudSync(db, rules).sync(api))
                    assertEquals("Sam", api.people?.first()?.name)
                    assertEquals("500 g", db.items().single { it.name == "Rice" }.amount)
                }
            }
            KitchenStore(fixture, key).use { db ->
                db.save(db.items().single { it.name == "Rice" }.copy(quantity = 400.toBigDecimal()))
                db.save(db.items().single { it.shopping }.copy(checked = true))
                db.photos.stage(bytes)
                db.saveRecipe(recipe)
            }
            // The browser changes accounts while reading the first page.
            // No partial snapshot or queued edits should cross that boundary.
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertEquals(3, sync.pending())
                    assertFalse(sync.awaitingReceipt())
                    assertEquals("400 g", db.items().single { it.name == "Rice" }.amount)
                    assertTrue(db.items().single { it.shopping }.checked)
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                }
            }
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                    db.save(db.items().single { it.shopping }.copy(note = "Steel cut"))
                }
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertTrue(sync.awaitingReceipt())
                    assertEquals(3, sync.sync(api))
                    verify(db, "350 g")
                    db.save(db.items().single { it.name == "Rice" }.copy(quantity = 325.toBigDecimal()))
                }
            }
            // A second identity change occurs after Apple accepted the write.
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                }
            }
            KitchenStore(fixture, key).use { db ->
                val rice = db.items().single { it.name == "Rice" }
                assertEquals("325 g", rice.amount)
                db.save(rice.copy(quantity = 300.toBigDecimal()))
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertTrue(sync.awaitingReceipt())
                    assertEquals(1, sync.sync(api))
                    verify(db, "300 g")
                }
            }
            // The same recipe has a new version. An identity change during
            // its download must leave the previous offline photo intact.
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    verify(db, "300 g")
                }
            }
            // The fixture adds a two-byte JPEG comment after the SOI.
            bytes = bytes.copyOfRange(0, 2) + byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0, 4, 65, 66) +
                bytes.copyOfRange(2, bytes.size)
            recipe = recipe.copy(photo = photoDigest(bytes))
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    assertEquals(0, CloudSync(db, rules).sync(api))
                    verify(db, "300 g")
                }
            }
        }
        isolated().use { fixture ->
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    assertTrue(db.items().isEmpty())
                    assertTrue(db.recipes().isEmpty())
                    assertEquals(0, CloudSync(db, rules).sync(api))
                    verify(db, "300 g")
                    db.putAway()
                }
            }
            // The owner increases the request after we stock it. A second
            // edit races the confirmed delete in the next browser session.
            for (boxes in listOf(3, 4)) {
                exchange(endpoint, review = HouseholdReview.Purchase) { api ->
                    KitchenStore(fixture, key).use { db ->
                        val sync = CloudSync(db, rules)
                        val issue = assertThrows(CheckoutConflict::class.java) { sync.sync(api) }
                        assertEquals("CHECKOUT_EDITED", issue.code)
                        assertFalse(sync.awaitingReceipt())
                        assertEquals(2, sync.pending())
                    }
                }
                KitchenStore(fixture, key).use { db ->
                    val review = db.checkoutReviews().single()
                    assertEquals("1 each", review.lot.amount)
                    assertEquals("$boxes box", CloudRecords.toFood(requireNotNull(review.request)).amount)
                    db.resolveCheckout(review, if (boxes == 3) CheckoutChoice.RemoveRequest else CheckoutChoice.KeepRequest, rules)
                }
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(1, sync.sync(api))
                    assertEquals("4 box", db.items().single { it.shopping }.amount)
                    assertEquals("1 each", db.items().single { !it.shopping && it.name == "Oats" }.amount)
                    assertTrue(db.checkoutReviews().isEmpty())
                    assertEquals(0, sync.pending())
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                    db.save(db.items().single { it.name == "Rice" }.copy(quantity = 275.toBigDecimal()))
                }
            }
            // This caller switch also loses a successful receipt. Both
            // cooks now change the same amount before the next session.
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                }
            }
            KitchenStore(fixture, key).use { db ->
                db.save(db.items().single { it.name == "Rice" }.copy(quantity = 250.toBigDecimal()))
            }
            for (owner in listOf(225, 175)) {
                exchange(endpoint, review = HouseholdReview.Amount) { api ->
                    KitchenStore(fixture, key).use { db ->
                        val sync = CloudSync(db, rules)
                        assertThrows(AmountConflict::class.java) { sync.sync(api) }
                        assertFalse(sync.awaitingReceipt())
                    }
                }
                KitchenStore(fixture, key).use { db ->
                    val decision = db.syncOverview(rules)!!.amounts.single()
                    if (owner == 225) assertEquals("275 g", decision.attempted)
                    assertEquals("250 g", decision.mine.amount)
                    assertEquals("Owner restocked", decision.mine.note)
                    assertEquals("$owner g", decision.theirs.amount)
                    db.resolveAmount(decision, true)
                }
            }
            for (writes in listOf(1, 0)) exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(writes, sync.sync(api))
                    val rice = db.items().single { it.name == "Rice" }
                    assertEquals("250 g", rice.amount)
                    assertEquals("Owner restocked", rice.note)
                    assertTrue(db.amountReviews().isEmpty())
                    assertFalse(sync.awaitingReceipt())
                    assertEquals(0, sync.pending())
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                }
            }
            // The owner adds a step while this device edits the original.
            KitchenStore(fixture, key).use { db ->
                db.saveRecipeEdit(recipe, recipe.copy(steps = listOf(recipe.steps.single().copy(text = "Mix gently."))))
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    assertEquals(1, CloudSync(db, rules).sync(api))
                    val merged = db.recipes().single()
                    assertEquals(listOf("Mix gently.", "Rest."), merged.steps.map { it.text })
                    assertEquals(recipe.steps.single().id, merged.steps.first().id)
                    val edited = merged.steps.last().copy(text = "Rest 4 minutes.")
                    recipe = merged.copy(steps = listOf(merged.steps.first(), edited))
                    db.saveRecipeEdit(merged, recipe)
                }
            }
            // The upload lands but the browser session changes before
            // confirmation. Both cooks keep editing the same step.
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                    val edited = recipe.steps.last().copy(text = "Rest 5 minutes.")
                    val newer = recipe.copy(steps = listOf(recipe.steps.first(), edited))
                    db.saveRecipeEdit(recipe, newer)
                    recipe = newer
                }
            }
            // The same step changes again after the first decision.
            for (minutes in listOf(10, 15)) {
                exchange(endpoint, review = HouseholdReview.Recipe) { api ->
                    KitchenStore(fixture, key).use { db ->
                        assertThrows(RecipeConflict::class.java) { CloudSync(db, rules).sync(api) }
                    }
                }
                KitchenStore(fixture, key).use { db ->
                    val decision = db.syncOverview(rules)!!.recipes.single()
                    assertEquals(setOf(RecipePart.Steps), decision.parts)
                    assertEquals(recipe, decision.mine)
                    assertEquals(if (minutes == 10) "Rest 4 minutes." else null, decision.attempted?.steps?.last()?.text)
                    assertEquals("Rest $minutes minutes.", decision.theirs.steps.last().text)
                    db.resolveRecipe(decision, RecipeChoice.Device)
                }
            }
            for (writes in listOf(1, 0)) exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(writes, sync.sync(api))
                    assertEquals(recipe, db.recipes().single())
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                    assertTrue(db.recipeReviews().isEmpty())
                    assertEquals(0, sync.pending())
                }
            }

            // One interrupted page covers a measurement and instructions.
            // Both need decisions even though Chrome reports just the first.
            fun changeBoth(grams: Int, minutes: Int) = KitchenStore(fixture, key).use { db ->
                db.save(db.items().single { it.name == "Rice" }.copy(quantity = grams.toBigDecimal()))
                val next = recipe.copy(steps = listOf(recipe.steps.first(),
                    recipe.steps.last().copy(text = "Rest $minutes minutes.")))
                db.saveRecipeEdit(recipe, next)
                recipe = next
            }
            changeBoth(220, 6)
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                }
            }
            changeBoth(210, 7)
            exchange(endpoint, review = HouseholdReview.Amount) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertThrows(AmountConflict::class.java) { sync.sync(api) }
                    assertFalse(sync.awaitingReceipt())
                }
            }
            KitchenStore(fixture, key).use { db ->
                val review = requireNotNull(db.syncOverview(rules))
                assertEquals("220 g", review.amounts.single().attempted)
                assertEquals("190 g", review.amounts.single().theirs.amount)
                assertEquals("210 g", review.amounts.single().mine.amount)
                assertEquals("Rest 6 minutes.", review.recipes.single().attempted!!.steps.last().text)
                db.resolveAmount(review.amounts.single(), true)
            }
            KitchenStore(fixture, key).use { db ->
                val decision = db.recipeReviews().single()
                assertEquals("Rest 9 minutes.", decision.theirs.steps.last().text)
                assertEquals(recipe, decision.mine)
                db.resolveRecipe(decision, RecipeChoice.Device)
            }
            for (writes in listOf(2, 0)) exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(writes, sync.sync(api))
                    assertEquals("210 g", db.items().single { it.name == "Rice" }.amount)
                    assertEquals(recipe, db.recipes().single())
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                    assertTrue(db.amountReviews().isEmpty())
                    assertTrue(db.recipeReviews().isEmpty())
                    assertFalse(sync.awaitingReceipt())
                    assertEquals(0, sync.pending())
                }
            }

            // A real offline cook updates the recipe and spends 50 g of
            // rice. The owner takes another 30 g before we see a receipt.
            KitchenStore(fixture, key).use { db ->
                val plan = db.planner.plan(recipe.ingredients, db.items(), 1.0)
                db.applyPlan(recipe, 1.0, plan, true, false, rules)
                assertEquals("160 g", db.items().single { it.name == "Rice" }.amount)
                recipe = db.recipes().single()
                assertNotNull(recipe.lastCookedAt)
            }
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                }
            }
            exchange(endpoint, review = HouseholdReview.Amount) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertThrows(AmountConflict::class.java) { sync.sync(api) }
                    assertFalse(sync.awaitingReceipt())
                }
            }
            KitchenStore(fixture, key).use { db ->
                val review = db.amountReviews().single()
                assertEquals("160 g", review.attempted)
                assertEquals("160 g", review.mine.amount)
                assertEquals("130 g", review.theirs.amount)
                db.resolveAmount(review, keepMine = false)
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(0, sync.sync(api))
                    assertEquals(0, sync.pending())
                    assertEquals("130 g", db.items().single { it.name == "Rice" }.amount)
                    assertEquals(recipe, db.recipes().single())
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                    assertTrue(db.readableDatabase.consumedLots().isEmpty())
                }
            }

            // The owner updates the old package's label while the phone
            // scans a replacement offline. Repeat with the roles reversed.
            val upc = "049000028911"
            val replacement = "96385074"
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    assertEquals(0, CloudSync(db, rules).sync(api))
                    val row = db.items().single { it.name == "Rice" }
                    assertEquals(upc, row.barcode)
                    db.saveEdit(row.copy(barcode = replacement))
                }
            }
            for (writes in listOf(1, 0)) exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(writes, sync.sync(api))
                    assertEquals(0, sync.pending())
                    val row = db.items().single { it.name == "Rice" }
                    assertEquals(replacement, row.barcode)
                    assertNull(row.foodFactsJSON)
                    assertEquals("Reseal bag", row.note)
                    if (writes == 0) db.saveEdit(row.copy(foodFactsJSON = """{"brand":"Previous"}"""))
                }
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals(0, sync.sync(api))
                    val row = db.items().single { it.name == "Rice" }
                    assertEquals(upc, row.barcode)
                    assertNull(row.foodFactsJSON)
                    assertEquals("130 g", row.amount)
                    assertEquals(0, sync.pending())
                    db.saveEdit(row.copy(quantity = 115.toBigDecimal()))
                }
            }
            // The phone closes before the snapshot. A new session then
            // loses the browser after the server applies the edit.
            exchange(endpoint, cancel = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertEquals("CANCELLED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertEquals(1, sync.pending())
                    assertFalse(sync.awaitingReceipt())
                }
            }
            exchange(endpoint, interrupted = true) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    val last = requireNotNull(sync.lastConfirmed())
                    assertEquals("CHANNEL_CLOSED", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                    assertTrue(sync.awaitingReceipt())
                    assertEquals(last, sync.lastConfirmed())
                    assertEquals("115 g", db.items().single { it.name == "Rice" }.amount)
                }
            }
            exchange(endpoint) { api ->
                KitchenStore(fixture, key).use { db ->
                    val sync = CloudSync(db, rules)
                    assertTrue(sync.awaitingReceipt())
                    assertEquals(0, sync.sync(api))
                    assertFalse(sync.awaitingReceipt())
                    assertEquals(0, sync.pending())
                    val row = db.items().single { it.name == "Rice" }
                    assertEquals("115 g", row.amount)
                    assertEquals("Reseal bag", row.note)
                    assertEquals(upc, row.barcode)
                    assertArrayEquals(bytes, db.photos.read(requireNotNull(recipe.photo)))
                }
            }
        }
    }
}
