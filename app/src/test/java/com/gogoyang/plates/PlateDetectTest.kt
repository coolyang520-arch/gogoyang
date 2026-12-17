package com.gogoyang.plates

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs

class PlateDetectTest {
    /** Raw YOLO output from Python for one ticket photo, with the boxes Python got from it. */
    @Test fun matchesPythonBoxes() {
        val lines = javaClass.classLoader!!.getResource("detect_case.txt")!!.readText().lines()
        val (w, h) = lines[0].split(' ').map { it.toInt() }
        val want = lines[1].split(' ').filter { it.isNotBlank() }.map { b -> b.split(',').map { it.toFloat() } }
        val out = lines[2].split(',').map { it.toFloat() }.toFloatArray()
        val n = out.size / 5
        val (r, px, py) = PlateDetect.letterbox(w, h)
        val got = PlateDetect.parse(out, n, r, px.toFloat(), py.toFloat())
        assertEquals(want.size, got.size)
        for ((a, b) in want.zip(got)) {
            assertEquals(a[0], b.score, 1e-3f)
            for ((x, y) in listOf(a[1] to b.x0, a[2] to b.y0, a[3] to b.x1, a[4] to b.y1)) {
                assert(abs(x - y) < 0.5f) { "box differs: $a vs $b" }
            }
        }
    }

    @Test fun letterboxKeepsAspect() {
        val (r, px, py) = PlateDetect.letterbox(480, 612)
        assertEquals(320f / 612f, r, 1e-6f)
        assertEquals(0, py)
        assertEquals((320 - Math.round(480 * r)) / 2, px)
    }
}
