package com.georgevina.souschef

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductFactsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val root = File("../../tests/fixtures/open-food-facts")
    private fun parse(id: String) = requireNotNull(ProductParser.parse(
        JSONObject(File(root, "$id.json").readText()).getJSONObject("product")))
    private val facts = """{"nutrition":{"proteinG":8},"futureField":true}"""
    private val nutrition = """{ "fatG": 3, "proteinG": 4, "energyKcal": 100, "sugarsG": 0 }"""

    @Test fun labelSuggestionIgnoresShortLinesAndBarcodeUrlAcceptsOnlyDigits() {
        assertEquals("Pixel Test Oats", "##\n\n   PIXEL test oats  \n500 g".labelName())
        assertEquals(120, "x".repeat(500).labelName().length)
        assertEquals("", " \nX".labelName())
        val url = ProductLookup.url("049000028911")
        assertEquals("world.openfoodfacts.org", url.host)
        assertEquals("/api/v2/product/049000028911.json", url.encodedPath)
        assertEquals(setOf("fields"), url.queryParameterNames)
        for (value in listOf("222", "123456789012345", "12345678/foo", "12345678?note")) {
            assertThrows(IllegalArgumentException::class.java) { ProductLookup.url(value) }
        }
    }

    @Test fun onlyTheRequestedPackageCanSupplyFactsOrAnImage() {
        for (file in root.listFiles()!!.filter { it.extension == "json" }) {
            ProductLookup.product(file.nameWithoutExtension, JSONObject(file.readText()))
        }
        val upc = "049000028911"
        fun response() = JSONObject(File(root, "$upc.json").readText())
        val facts = ProductLookup.product(upc, response()).facts
        for (wrong in listOf("49000028911", "00049000028911", "123456789012", "abc$upc")) {
            assertThrows(ProductMissing::class.java) { ProductLookup.product(upc, response().put("code", wrong)) }
            val json = response()
            json.getJSONObject("product").put("code", wrong)
            assertThrows(ProductMissing::class.java) { ProductLookup.product(upc, json) }
        }
        assertNull(ProductLookup.preview(facts, "00049000028911"))
        assertNull(ProductLookup.preview(facts, "49000028911"))
    }

    @Test fun sameProductsAsIosGivePackChoicesServingsAndDietaryBadges() {
        for (file in root.listFiles()!!.filter { it.extension == "json" }) parse(file.nameWithoutExtension)
        val soda = parse("049000028911")
        assertEquals("Beverages", soda.category)
        assertNotNull(ProductLookup.preview(soda.facts, "049000028911"))
        assertNull(ProductLookup.preview(soda.facts, "123456789012"))
        assertNull(ProductLookup.preview(JSONObject().put("imageFrontUrl", "https://example.org/front.jpg"), "049000028911"))
        assertEquals("100ml", soda.facts.getString("nutritionBasis"))
        assertEquals(listOf(PackageChoice(12.0, "can"), PackageChoice(144.0, "fl oz")), soda.facts.packageChoices())
        assertEquals(12.0, soda.facts.getJSONObject("packaging").getDouble("eachAmount"), 0.0)
        val cereal = parse("016000275287")
        assertEquals("Grains & Rice", cereal.category)
        assertEquals(listOf(PackageChoice(18.0, "oz"), PackageChoice(1.0, "box")), cereal.facts.packageChoices())
        assertEquals(13, cereal.facts.getJSONObject("serving").getInt("perPackage"))
        assertEquals(140, cereal.facts.getJSONObject("nutritionPerServing").getInt("energyKcal"))
        val soup = parse("041196910759")
        assertEquals("Canned Goods", soup.category)
        assertEquals("g", soup.facts.getJSONObject("serving").getString("unit"))
        assertEquals(249, soup.facts.getJSONObject("serving").getInt("amount"))
        assertEquals(2, soup.facts.getJSONObject("serving").getInt("perPackage"))
        assertEquals(listOf(PackageChoice(400.0, "g")), parse("3017620422003").facts.packageChoices())
        assertTrue(parse("5000159484695").facts.packageChoices().isEmpty())
        assertEquals("freezer", parse("0013800047199").facts.getString("storage"))
        assertEquals("fridge", parse("0894700010137").facts.getString("storage"))
        assertEquals(listOf("Vegetarian","Organic","Gluten-free","Kosher","Palm oil free"), parse("0096619483556").facts.badges())
        assertEquals(listOf("Vegan","Palm oil free"), parse("096619756803").facts.badges())
    }

    @Test fun packageMeasuresAndNutritionConversionsFollowProductParser() {
        assertEquals(listOf("oz","g"), ProductParser.measures("18 oz (510 g)").map { it.unit })
        assertEquals(330.0, ProductParser.measures("33 cl").single().amount, 0.0)
        assertEquals(1.5, ProductParser.measures("1,5 l").single().amount, 0.0)
        assertEquals(6, ProductParser.packaging(JSONObject("""{"quantity":"6 x 330 ml"}"""))!!.getInt("count"))
        assertEquals("fl oz", ProductParser.packaging(JSONObject("""{"quantity":"12 oz","product_quantity_unit":"ml"}"""))!!.getString("unit"))
        val product = ProductParser.parse(JSONObject("""{"product_name":"SPAGHETTI - 500 g","serving_size":"50 g",
            "nutriments":{"energy_serving":418.4,"sodium_serving":0.2}}"""))!!
        assertEquals("Spaghetti", product.name)
        assertEquals(100, product.facts.getJSONObject("nutritionPerServing").getInt("energyKcal"))
        assertEquals(200, product.facts.getJSONObject("nutrition").getInt("energyKcal"))
        assertEquals(1, product.facts.getJSONObject("nutrition").getInt("saltG"))
        assertEquals(Place.Pantry, ProductParser.storage("Store in a cool, dry place. Refrigerate after opening.", emptyList()))
        assertEquals(Place.Fridge, ProductParser.storage("Keep refrigerated. Once opened, use within 3 days.", emptyList()))
        assertEquals(Place.Pantry, ProductParser.storage(null, listOf("en:dairies", "en:uht-milks")))
        assertEquals("Beverages", ProductParser.category(listOf("en:fruits-based-foods", "en:fruit-juices")))
    }

    @Test fun schemaEightUpgradePreservesFoodAndCloudProjectionRetainsOriginalBytes() {
        val stock = Food(name = "Oats", barcode = "00000000", quantity = "0.250".toBigDecimal(), unit = "kg")
        KitchenStore(app).use { db ->
            db.save(stock)
            db.writableDatabase.beforeCommunityUpdates()
            db.writableDatabase.beforeLabels()
            db.writableDatabase.version = 8
        }
        val updated = stock.copy(nutritionJSON = nutrition, foodFactsJSON = facts)
        KitchenStore(app).use { db ->
            assertEquals(stock, db.items().single())
            assertEquals(17, db.readableDatabase.version)
            db.saveEdit(updated)
        }
        KitchenStore(app).use { db -> assertEquals(updated, db.items().single()) }
        val row = CloudRecords.food(updated)
        val restored = CloudRecords.canonical(CloudRecords.fromWire(row.wire()))
        assertEquals(row, restored)
        assertEquals(facts, CloudRecords.toFood(restored).foodFactsJSON)
        assertEquals(nutrition, updated.effectiveNutrition().edit(nutrition))
        assertEquals(setOf("quantity"), CloudMerge.changes(mapOf(row.id to row),
            mapOf(row.id to CloudRecords.food(updated.adjust(true)))).single().keys)
        assertNull(updated.asPurchase().foodFactsJSON)
        assertNull(updated.asPurchase().nutritionJSON)
    }

    @Test fun labelsAreSharedAcrossBatchesOnlyAndRolledBackWithRejectedEdits() {
        val first = Food(name = "Oat milk", expires = LocalDate.of(2019, 1, 1))
        val next = Food(name = "OAT  MILK", foodFactsJSON = facts, brand = "Another")
        val shopping = first.asPurchase()
        KitchenStore(app).use { db ->
            listOf(first,next,shopping).forEach(db::save)
            val update = first.copy(nutritionJSON = nutrition)
            assertThrows(android.database.SQLException::class.java) {
                db.saveEdit(update.copy(quantity = java.math.BigDecimal.ZERO))
            }
            assertTrue(db.items().all { it.nutritionJSON == null })
            db.saveEdit(update)
            val other = db.items().single { it.id == next.id }
            assertEquals(next.copy(nutritionJSON = nutrition), other)
            assertEquals(shopping, db.items().single { it.shopping })
            db.saveEdit(first)
            assertEquals(next, db.items().single { it.id == next.id })
            assertEquals(8.0, next.effectiveNutrition()[Nutrient.Protein])
            assertEquals(facts, Refill(next, true).apply(first, false).foodFactsJSON)
        }
    }

    @Test fun linkedIngredientsUseMassVolumeAndReasonsForExcludedRows() {
        val stock = listOf(Food(name = "Oats", nutritionJSON = nutrition), Food(name = "Milk", foodFactsJSON = facts),
            Food(name = "Water"), Food(name = "Apple", shopping = true, nutritionJSON = nutrition))
        val recipe = Recipe(servings = 2, ingredients = listOf(Ingredient("Rolled oats", 0.2, "kg", mappingLabel = "Oats"),
            Ingredient("Milk", 100.0, "ml"), Ingredient("Water", 1.0, "cup"),
            Ingredient("Oats"), Ingredient("Oats", 2.0, "box"), Ingredient("Apple", 2.0, "kg")))
        val estimate = recipe.estimate(stock)
        assertTrue(estimate.approximate)
        assertEquals(2, estimate.counted)
        assertEquals(100.0, estimate.perServing[Nutrient.Energy])
        assertEquals(8.0, estimate.perServing[Nutrient.Protein])
        assertEquals(0.0, estimate.perServing[Nutrient.Sugars])
        assertFalse(estimate.perServing.containsKey(Nutrient.Salt))
        assertEquals(listOf("Water · No nutrition facts", "Oats · No amount", "Oats · Unit has no weight",
            "Apple · Not in pantry"), estimate.missing)
    }
}
