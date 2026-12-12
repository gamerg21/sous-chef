package com.georgevina.souschef

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ShakeRecognizerTest {
    private fun recognize(n: Int, sample: (Int) -> Triple<Double, Double, Double>): Boolean {
        val recognizer = ShakeRecognizer()
        repeat(60) { recognizer.add(0.0, 0.0, -1.0, it / 60.0) }
        return (0 until n).any {
            val (x, y, z) = sample(it)
            recognizer.add(x, y, z, 1 + it / 60.0)
        }
    }

    @Test fun deliberateReversalsActivateButRingingAndSlowMovementDoNot() {
        assertTrue(recognize(60) { Triple(2.5 * sin(2 * PI * 4 * it / 60), 0.0, -1.0) })
        assertFalse(recognize(4) { Triple(if (it % 2 == 0) 3.0 else -3.0, 0.0, -1.0) })
        assertFalse(recognize(120) { Triple(2.5 * sin(2 * PI * it / 60), 0.0, -1.0) })
        assertFalse(recognize(90) {
            val angle = it / 90.0 * PI / 2
            Triple(0.0, -sin(angle), -cos(angle) + 0.4 * sin(2 * angle))
        })
    }

    @Test fun couchDropAndFaceDownLandingDoNotOfferUndo() {
        assertFalse(recognize(144) {
            when (it) {
                in 0..17 -> Triple(0.0, 0.0, 0.0)
                18 -> Triple(0.3, 0.2, -4.0)
                19 -> Triple(-0.2, 0.0, -3.0)
                else -> Triple(0.0, 0.0, listOf(-1.6, 0.2, -0.4).getOrNull(it - 20) ?: -1.0)
            }
        })
        assertFalse(recognize(144) {
            Triple(0.0, 0.0, if (it < 18) 0.0 else listOf(3.5, 2.2, 0.6).getOrNull(it - 18) ?: 1.0)
        })
    }
}
