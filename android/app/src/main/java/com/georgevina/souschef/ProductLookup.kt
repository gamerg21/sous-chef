package com.georgevina.souschef

import android.content.Context
import androidx.core.content.edit
import com.google.zxing.RGBLuminanceSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException

internal class ProductSettings(context: Context) {
    private val prefs = context.getSharedPreferences("lookups", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("openFoodFacts", true)
        set(value) = prefs.edit { putBoolean("openFoodFacts", value) }
}

internal class ProductMissing : IOException()

internal object ProductLookup {
    private const val FIELDS = "code,product_name,product_name_en,generic_name,generic_name_en,abbreviated_product_name," +
        "brands,quantity,product_quantity,product_quantity_unit,serving_size,serving_quantity,serving_quantity_unit," +
        "packagings,categories_tags,labels_tags,ingredients_text,ingredients_text_en,allergens_tags,traces_tags," +
        "ingredients_analysis_tags,nutriscore_grade,nova_group,ecoscore_grade,environmental_score_grade," +
        "image_front_url,image_front_small_url,image_nutrition_url,image_ingredients_url,nutriments," +
        "nutrition_data_per,conservation_conditions,conservation_conditions_en"

    fun digits(raw: String) = raw.filter { it in '0'..'9' }

    // A UPC-A scanner can report the equivalent EAN-13 with one extra
    // zero. Shorter codes and GTIN-14 packages remain distinct.
    fun sameCode(first: String, second: String): Boolean {
        fun key(code: String) = if (code.length == 13) code.removePrefix("0") else code
        val a = digits(first)
        val b = digits(second)
        if (a.length !in 8..14 || b.length !in 8..14) return first.trim() == second.trim()
        return key(a) == key(b)
    }

    fun url(code: String): okhttp3.HttpUrl {
        require(code.matches(Regex("[0-9]{8,14}")))
        return "https://world.openfoodfacts.org/api/v2/product/$code.json".toHttpUrl()
            .newBuilder().addQueryParameter("fields", FIELDS).build()
    }

    // Only load the front of the requested product, during an explicit
    // lookup. Never follow an arbitrary URL received through a household.
    private val front = Regex("""https://images\.openfoodfacts\.org/images/products/([0-9/]{8,20})/front(?:_[a-z]{2})?\.[0-9]+\.(?:200|400)\.jpg""")
    fun preview(facts: JSONObject, code: String): String? =
        listOf("imageFrontSmallUrl", "imageFrontUrl").firstNotNullOfOrNull { field ->
            facts.labelText(field)?.takeIf { url ->
                val id = front.matchEntire(url)?.groupValues?.get(1)?.replace("/", "")
                id != null && sameCode(id, code)
            }
        }

    suspend fun lookup(code: String, settings: ProductSettings): Product {
        check(settings.enabled)
        return product(code, JSONObject(RecipeWeb.json(url(code))))
    }

    internal fun product(code: String, json: JSONObject): Product {
        if (json.optInt("status") != 1) throw ProductMissing()
        val product = json.optJSONObject("product") ?: throw ProductMissing()
        for (source in listOf(json, product)) {
            if (source.isNull("code")) continue
            val returned = source.optString("code")
            if (returned.any { it !in '0'..'9' } || !sameCode(code, returned)) throw ProductMissing()
        }
        return ProductParser.parse(product) ?: throw ProductMissing()
    }

    // Only product symbologies. Ignore QR codes, links and unrelated text.
    fun readBarcode(bytes: ByteArray): String? {
        val bitmap = PhotoCodec.decode(bytes, 1800)
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        try { bitmap.getPixels(pixels, 0, w, 0, 0, w, h) } finally { bitmap.recycle() }
        val luminance = RGBLuminanceSource(w, h, pixels).matrix
        return ProductDecoder(still = true).readPlane(java.nio.ByteBuffer.wrap(luminance), w, 1, w, h)
    }
}
