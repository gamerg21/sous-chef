package com.georgevina.souschef

// Same thresholds as iOS ShakeDetector.swift. Inputs are g and seconds.
internal class ShakeRecognizer {
    private data class Swing(val time: Double, val x: Double, val y: Double, val z: Double)
    private val swings = ArrayDeque<Swing>()
    private var gx = Double.NaN
    private var gy = 0.0
    private var gz = 0.0

    fun add(x: Double, y: Double, z: Double, time: Double): Boolean {
        if (gx.isNaN()) {
            gx = x
            gy = y
            gz = z
            return false
        }
        gx = 0.9 * gx + 0.1 * x
        gy = 0.9 * gy + 0.1 * y
        gz = 0.9 * gz + 0.1 * z
        val dx = x - gx
        val dy = y - gy
        val dz = z - gz
        if (dx * dx + dy * dy + dz * dz < 1.3 * 1.3) return false
        while (swings.isNotEmpty() && time - swings.first().time > 1.0) swings.removeFirst()
        swings.lastOrNull()?.let {
            if (time - it.time < 0.06 || dx * it.x + dy * it.y + dz * it.z >= 0) return false
        }
        swings.addLast(Swing(time, dx, dy, dz))
        if (swings.size < 4) return false
        swings.clear()
        return true
    }
}
