package com.gogoyang.plates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateDecodeTest {
    /** Logits produced by the trained model in Python, with the plate Python decoded from them. */
    @Test fun matchesPythonDecoding() {
        val text = javaClass.classLoader!!.getResource("decode_cases.txt")!!.readText()
        var n = 0
        for (line in text.lines()) {
            if (line.isBlank()) continue
            val (want, nums) = line.split('|')
            val logits = nums.split(',').map { it.toFloat() }.toFloatArray()
            val steps = logits.size / PlateDecode.NCLS
            assertEquals(want, PlateDecode.decode(logits, steps).first)
            n++
        }
        assertTrue(n >= 30)
    }

    @Test fun plateShapes() {
        assertTrue(PlateDecode.plausible("MDA3863"))
        assertTrue(PlateDecode.plausible("137KTB"))
        assertTrue(PlateDecode.plausible("BIO613"))
        assertFalse(PlateDecode.plausible("00"))
        assertFalse(PlateDecode.plausible("X000"))
    }
}
