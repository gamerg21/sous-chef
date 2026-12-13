package com.georgevina.souschef

import java.util.TimeZone

internal fun inZone(name: String, block: () -> Unit) {
    val original = TimeZone.getDefault()
    try {
        TimeZone.setDefault(TimeZone.getTimeZone(name))
        block()
    } finally {
        TimeZone.setDefault(original)
    }
}
