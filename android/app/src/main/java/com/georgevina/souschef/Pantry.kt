package com.georgevina.souschef

import androidx.core.database.sqlite.transaction
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

internal val categories = listOf("Produce", "Dairy", "Meat & Seafood", "Pantry", "Frozen", "Bakery",
    "Beverages", "Canned Goods", "Grains & Rice", "Pasta & Noodles", "Spices & Seasonings",
    "Condiments & Sauces", "Snacks", "Other")

internal enum class PantrySort(val title: String) {
    Name("Name"), Expiry("Expiring soonest"), Recent("Recently added")
}

internal val Food.out get() = quantity.signum() <= 0
internal fun Food.past(today: LocalDate) = !shopping && !out && expires?.isBefore(today) == true
internal fun Food.useSoon(today: LocalDate, days: Int) =
    !shopping && !out && expires != null && expires <= today.plusDays(days.toLong())

internal fun Food.adjust(increase: Boolean): Food {
    val step = if (normalizeName(unit) in setOf("g", "ml")) BigDecimal(50) else BigDecimal.ONE
    val next = (quantity + (if (increase) step else -step)).max(BigDecimal.ZERO)
        .setScale(3, RoundingMode.HALF_UP).stripTrailingZeros()
    return copy(quantity = next, expires = if (out) null else expires)
}

// Preserve the date until the user answers the past-date prompt. Clear it
// and record the outcome in the same transaction as the quantity change.
internal fun KitchenStore.saveEdit(item: Food, wasted: Boolean? = null, today: LocalDate = LocalDate.now()) {
    writableDatabase.transaction {
        photos.attach(item.photo)
        val pantry = if (item.shopping) emptyList() else items().filterNot { it.shopping }
        val old = pantry.firstOrNull { it.id == item.id }
        if (!item.shopping && old?.nutritionJSON != item.nutritionJSON) {
            // Only an explicit nutrition edit propagates. Never propagate a
            // batch's package, barcode, photo, or a downloaded cloud snapshot.
            val name = normalizeName(item.name)
            for (batch in pantry) if (batch.id != item.id && normalizeName(batch.name) == name) {
                save(batch.copy(nutritionJSON = item.nutritionJSON))
            }
        }
        if (!item.shopping && item.out) {
            if (old != null && !old.out && item.expires != null) {
                val past = item.expires < today
                if (past && wasted == null) throw android.database.SQLException("Choose an outcome")
                val outcome = PantryOutcome(item.name, past && wasted == true, today, item.expires)
                recordOutcome(outcome)
                linkEdits(listOf(item.id, outcome.id))
            }
            save(item.copy(expires = null))
        } else save(item)
    }
}

// Match localizedStandardCompare, including "Batch 2" before "Batch 10".
internal fun kitchenNameOrder() = android.icu.text.Collator.getInstance().apply {
    strength = android.icu.text.Collator.SECONDARY
    if (this is android.icu.text.RuleBasedCollator) setNumericCollation(true)
}

internal fun pantryNames(items: List<Food>, input: String): List<String> {
    val key = normalizeName(input)
    if (key.length < 2) return emptyList()
    val term = foldDiacritics(key)
    return items.asSequence().filterNot { it.shopping }.map { it.name }.distinct()
        .filter { name ->
            val candidate = normalizeName(name)
            candidate != key && foldDiacritics(candidate).contains(term)
        }.sorted().take(4).toList()
}

internal fun pantryRows(items: List<Food>, query: String, place: Place?, soon: Boolean,
                        sort: PantrySort, today: LocalDate, days: Int): List<Food> {
    val search = foldDiacritics(query.trim())
    val matches = items.filter { food ->
        !food.shopping && (place == null || food.place == place) && (!soon || food.useSoon(today, days)) &&
            (search.isEmpty() || listOf(food.name, food.brand, food.category).any {
                foldDiacritics(it).contains(search, ignoreCase = true)
            })
    }
    val names = kitchenNameOrder()
    return matches.sortedWith(compareBy<Food> { it.out }
        .thenBy { if (soon || it.out) 0 else it.place.ordinal }
        .thenBy { if (!it.out && (soon || sort == PantrySort.Expiry)) it.expires ?: LocalDate.MAX else LocalDate.MAX }
        .thenByDescending { if (!soon && sort == PantrySort.Recent) it.createdAt else 0L }
        .thenComparator { a, b -> names.compare(a.name, b.name) })
}

internal fun pantryExpiry(date: LocalDate, days: Long): String = when {
    days < 0 -> "Expired ${-days}d ago"
    days == 0L -> "Expires today"
    days == 1L -> "Expires tomorrow"
    days <= 5L -> "$days days left"
    else -> date.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
}

internal fun List<PantryOutcome>.tally(today: LocalDate): String? {
    val month = monthOutcomes(today)
    if (month.total == 0) return null
    return "This month · ${month.used} used · ${month.wasted} thrown away"
}

internal data class Refill(val target: Food, val strong: Boolean) {
    val defaultOn get() = strong && target.out

    fun apply(purchase: Food, chosePlace: Boolean): Food = with(target) {
        // A name-only refill can be a different package. Keep ingredients
        // and allergens with the barcode that survives the refill.
        val differentPackage = barcode.isNotBlank() && purchase.barcode.isNotBlank() &&
            !ProductLookup.sameCode(barcode, purchase.barcode)
        if (out) copy(quantity = purchase.quantity, unit = purchase.unit, place = purchase.place,
            expires = if (purchase.out) null else purchase.expires, brand = purchase.brand.ifBlank { brand },
            barcode = purchase.barcode.ifBlank { barcode }, category = purchase.category.ifBlank { category },
            note = purchase.note.ifBlank { note }, photo = purchase.photo ?: photo,
            nutritionJSON = purchase.nutritionJSON ?: nutritionJSON, foodFactsJSON = purchase.foodFactsJSON ?: foodFactsJSON.takeUnless { differentPackage })
        else copy(quantity = (quantity + purchase.quantity).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros(),
            place = if (chosePlace) purchase.place else place, expires = expires ?: purchase.expires,
            brand = brand.ifBlank { purchase.brand }, barcode = barcode.ifBlank { purchase.barcode },
            category = category.ifBlank { purchase.category }, note = note.ifBlank { purchase.note },
            photo = purchase.photo ?: photo, nutritionJSON = nutritionJSON ?: purchase.nutritionJSON,
            foodFactsJSON = foodFactsJSON ?: purchase.foodFactsJSON.takeUnless { differentPackage })
    }
}

internal object RefillMatch {
    private val qualifiers = stems("organic whole fresh large medium small extra jumbo natural original classic pure raw " +
        "low reduced free fat nonfat lowfat skim skimmed lite light unsalted salted 1% 2% grade a aa the of and").toSet()
    private val different = stems("oat almond soy coconut cashew rice hemp pea goat sheep chocolate strawberry vanilla " +
        "peanut nut sunflower apple sour ice cream sweet evaporated condensed powdered dried frozen").toSet()
    private fun core(parts: List<String>) = parts.filterNot { it in qualifiers }.ifEmpty { parts }
    private fun foodWords(name: String, brand: String): List<String> {
        val food = stems(name)
        val label = stems(brand)
        if (label.isEmpty() || label.size >= food.size) return food
        return when (label) {
            food.take(label.size) -> food.drop(label.size)
            food.takeLast(label.size) -> food.dropLast(label.size)
            else -> food
        }
    }

    private fun canonical(unit: String) = Units.find(unit)?.label ?: normalizeName(unit)

    fun placeholder(stock: List<Food>, purchase: Food): Food? {
        val wanted = foodWords(purchase.name, purchase.brand)
        if (wanted.isEmpty()) return null
        return stock.filter { !it.shopping && it.out && normalizeName(it.unit) == normalizeName(purchase.unit) &&
            foodWords(it.name, it.brand) == wanted }.maxByOrNull { it.createdAt }
    }

    fun best(stock: List<Food>, name: String, brand: String, barcode: String, unit: String): Refill? {
        val pantry = stock.filterNot { it.shopping }
        val words = foodWords(name, brand)
        val code = barcode.trim()
        fun codeMatch(row: Food) = code.isNotEmpty() && ProductLookup.sameCode(code, row.barcode)
        fun preferred(rows: List<Food>) = rows.maxWithOrNull(compareBy<Food> { it.out }
            .thenBy { codeMatch(it) }.thenBy { it.createdAt })
        preferred(pantry.filter { (it.out || canonical(unit) == canonical(it.unit)) &&
            (codeMatch(it) || words.isNotEmpty() && foodWords(it.name, it.brand) == words) })?.let {
            return Refill(it, true)
        }
        val wanted = core(words)
        if (wanted.isEmpty()) return null
        val loose = pantry.map { it to core(foodWords(it.name, it.brand)) }.filter { (_, parts) ->
            parts.isNotEmpty() && (parts.containsAll(wanted) || wanted.containsAll(parts))
        }
        val first = loose.firstOrNull()?.second ?: return null
        if (first.last() != wanted.last() || loose.any { it.second.toSet() != first.toSet() }) return null
        if (((first - wanted.toSet()) + (wanted - first.toSet())).any { it in different }) return null
        return preferred(loose.map { it.first }.filter { it.out })?.let { Refill(it, false) }
    }
}
