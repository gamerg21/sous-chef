package com.georgevina.souschef

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class CookTimer(
    val label: String,
    val seconds: Int,
    val started: Long = System.currentTimeMillis(),
    val customStep: Int? = null,
    val id: String = newId(),
) {
    init {
        require(seconds in 1..(if (customStep == null) 86400 else MAX_CUSTOM))
        require(label.isNotBlank() && (customStep == null || customStep >= 0))
    }

    val ends get() = started + seconds * 1000L
    fun remaining(now: Long) = ((ends - now).coerceIn(0, seconds * 1000L) + 999L).div(1000L).toInt()

    companion object {
        const val MAX_CUSTOM = 12 * 3600
        private val duration = Regex(
            """(\d+(?:\.\d+)?)(?:\s*(?:-|–|to)\s*(\d+(?:\.\d+)?))?\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b""",
            RegexOption.IGNORE_CASE
        )

        fun durations(text: String) = duration.findAll(text).mapNotNull { match ->
            val (from, upper, unit) = match.destructured
            val value = upper.ifBlank { from }.toDoubleOrNull() ?: return@mapNotNull null
            val factor = when (unit.first().lowercaseChar()) { 'h' -> 3600; 'm' -> 60; else -> 1 }
            (value * factor).toInt().takeIf { it in 1..86400 }
        }.distinct().toList()

        fun describe(seconds: Int) = when {
            seconds % 3600 == 0 -> "${seconds / 3600}-hour"
            seconds % 60 == 0 -> "${seconds / 60}-minute"
            else -> "$seconds-second"
        }

        fun clock(seconds: Int): String = if (seconds < 3600)
            String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
        else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)

        fun encode(timers: List<CookTimer>) = JSONArray().apply {
            timers.forEach { timer ->
                put(JSONObject().put("id", timer.id).put("label", timer.label).put("seconds", timer.seconds)
                    .put("started", timer.started).put("customStep", timer.customStep))
            }
        }.toString()

        fun decode(text: String): List<CookTimer> {
            val array = JSONArray(text)
            return List(array.length()) { index ->
                with(array.getJSONObject(index)) {
                    CookTimer(getString("label"), getInt("seconds"), getLong("started"),
                        if (isNull("customStep")) null else getInt("customStep"), getString("id"))
                }
            }
        }
    }
}

internal fun List<CookTimer>.ordered(now: Long) = sortedWith(compareBy<CookTimer> { it.ends <= now }
    .thenBy { if (it.ends <= now) -it.ends else it.ends })

internal fun CookSession.add(timer: CookTimer): CookSession {
    if (timers.any { it.id == timer.id || (timer.customStep == null && it.customStep == null &&
            it.label == timer.label && it.seconds == timer.seconds) }) return this
    return copy(timers = timers + timer)
}

internal fun CookSession.place(steps: Int) = when {
    page <= 0 -> "Ingredients"
    page > steps -> "Finishing up"
    else -> "Step $page of $steps"
}
