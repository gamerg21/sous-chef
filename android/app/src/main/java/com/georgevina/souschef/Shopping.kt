package com.georgevina.souschef

import androidx.core.database.sqlite.transaction
import java.math.BigDecimal

internal fun shoppingEntry(input: String, rules: Placement): Food {
    val line = input.trim()
    require(line.isNotEmpty())
    // "Half and half" names a dairy product, even at the start of a spoken list.
    val parsed = IngredientParser.parse(line).takeIf {
        it.quantity != null && it.name.isNotBlank() && !normalizeName(line).startsWith("half and half")
    }
    val name = parsed?.name ?: line
    val category = Aisles.guess(name).orEmpty()
    return Food(name = name, quantity = parsed?.quantity?.toBigDecimal()?.stripTrailingZeros() ?: BigDecimal.ONE,
        unit = parsed?.unit.orEmpty(), unspecified = parsed == null, shopping = true,
        category = category, note = parsed?.note.orEmpty(), place = rules.suggest(name, category) ?: Place.Pantry)
}

// Format only at the display boundary. Purchases and sync retain the original decimal and unit.
internal val Food.shoppingAmount: String
    get() = Units.amount(if (unspecified) null else quantity.toDouble(), unit)

internal class ShoppingList(items: List<Food>) {
    val all = items.filter { it.shopping }.sortedWith(compareBy<Food> { it.createdAt }.thenBy { it.id })
    val cart = all.filter { it.checked }
    val open = all.filterNot { it.checked }
    val aisles = open.groupBy { it.category.ifBlank { "Other" } }.toSortedMap(
        compareBy<String> { categories.indexOf(it).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }.thenBy { it })

    fun share() = (listOf("Shopping list") + open.map { "☐ " + (it.shoppingAmount + " " + it.name).trim() }).joinToString("\n")
}

// Compare the confirmed rows again inside the write. Never clear a purchase
// that another edit changed, or overwrite a record on undo.
internal fun KitchenStore.changeGroceries(rows: List<Food>, restore: Boolean) {
    require(rows.isNotEmpty() && rows.all { it.shopping } && rows.distinctBy { it.id }.size == rows.size)
    writableDatabase.transaction {
        val current = items().associateBy { it.id }
        for (row in rows) {
            if (current[row.id] != (if (restore) null else row)) throw FoodChanged()
            if (restore) {
                photos.attach(row.photo)
                save(row)
            } else {
                remove(row)
                row.photo?.let { execSQL("UPDATE photos SET staged=? WHERE digest=?", arrayOf<Any>(System.currentTimeMillis(), it)) }
            }
        }
    }
}
