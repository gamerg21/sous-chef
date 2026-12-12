package com.georgevina.souschef

import java.text.Collator
import org.json.JSONArray
import org.json.JSONException

// Transient display values only. Membership and permissions always come from
// CloudKit, never the names or badges shown here.
data class HouseholdPerson(
    val name: String,
    val owner: Boolean,
    val invited: Boolean,
    val me: Boolean,
    val detail: String? = null,
    val named: Boolean = true,
) {
    val badge get() = listOfNotNull(
        "Owner".takeIf { owner },
        "Invited".takeIf { invited },
        "You".takeIf { me && name != "You" },
    ).joinToString(" · ")
    override fun toString() = "HouseholdPerson($badge)"
}

internal fun householdPeople(rows: JSONArray?, key: HouseholdKey): List<HouseholdPerson>? {
    if (rows == null || rows.length() !in 1..100) return null
    val people = mutableListOf<HouseholdPerson>()
    val invalid = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")
    fun label(value: Any?, limit: Int) = (value as? String)?.trim()
        ?.takeIf { it.isNotEmpty() && it.length <= limit && !invalid.containsMatchIn(it) }
    try {
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val owner = row.opt("owner") as? Boolean ?: return null
            val invited = row.opt("invited") as? Boolean ?: return null
            val me = row.opt("me") as? Boolean ?: return null
            if ((owner || me) && invited || owner && me == key.shared || me && !owner && !key.shared) return null
            val name = label(row.opt("name"), 321)
            val address = if (!key.shared && invited) label(row.opt("address"), 160) else null
            val fallback = when {
                me -> "You"
                owner -> "Kitchen owner"
                invited -> "Invited person"
                else -> "Household member"
            }
            people.add(HouseholdPerson(name ?: address ?: fallback, owner, invited, me,
                address?.takeIf { name != null && name != it }, name != null))
        }
    } catch (_: JSONException) {
        return null
    }
    if (people.count { it.owner } != 1 || people.count { it.me } > 1) return null
    val collator = Collator.getInstance()
    return people.sortedWith(compareByDescending<HouseholdPerson> { it.owner }
        .thenBy { it.invited }.thenComparator { a, b -> collator.compare(a.name, b.name) })
}

internal fun List<HouseholdPerson>.kitchenSummary(shared: Boolean): String {
    if (shared) {
        val person = firstOrNull { it.owner && it.named } ?: return "Shared kitchen"
        return person.name.substringBefore(' ') + "’s kitchen"
    }
    val joined = count { !it.owner && !it.invited }
    val waiting = count { it.invited }
    return when {
        joined > 1 -> "Shared with $joined people"
        joined == 1 -> "Shared with 1 person"
        waiting > 1 -> "$waiting invites waiting"
        waiting == 1 -> "Invite waiting"
        else -> "Just you"
    }
}
