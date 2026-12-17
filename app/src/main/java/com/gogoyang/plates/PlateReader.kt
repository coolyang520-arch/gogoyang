package com.gogoyang.plates

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Decoding of the plate reader's output, kept free of Android classes so it can be unit-tested.
 * Must match decode in train_crnn.py (greedy CTC + Taiwan plate rules).
 */
object PlateDecode {
    const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    const val NCLS = CHARS.length + 1  // 0 = CTC blank
    private val DIG = (0 until 10).map { it + 1 }
    private val LET = (10 until 36).map { it + 1 }

    class Emit(val k: Int, val p: FloatArray, val t: Int)

    /** logits laid out [class][time] (ONNX output 1 x NCLS x T). Returns (plate, confidence 0..1). */
    fun decode(logits: FloatArray, steps: Int): Pair<String, Float> {
        val emits = greedy(logits, steps)
        val conf = if (emits.isEmpty()) 0f else emits.minOf { it.p[it.k] }
        return applyRules(emits) to conf
    }

    fun greedy(logits: FloatArray, steps: Int): List<Emit> {
        val out = ArrayList<Emit>()
        var prev = 0
        for (t in 0 until steps) {
            var mx = Float.NEGATIVE_INFINITY
            for (c in 0 until NCLS) mx = max(mx, logits[c * steps + t])
            val p = FloatArray(NCLS)
            var sum = 0f
            for (c in 0 until NCLS) { p[c] = exp(logits[c * steps + t] - mx); sum += p[c] }
            var k = 0
            for (c in 0 until NCLS) { p[c] /= sum; if (p[c] > p[k]) k = c }
            if (k != 0 && k != prev) out.add(Emit(k, p, t))
            else if (k != 0 && k == prev && p[k] > out.last().p[k]) out[out.size - 1] = Emit(k, p, out.last().t)
            prev = k
        }
        return out
    }

    private fun ch(k: Int) = CHARS[k - 1]
    private fun argIn(p: FloatArray, ids: List<Int>) = ids.maxBy { p[it] }

    /**
     * Motorcycle formats: 7 chars = AAA-9999; 6 chars = 999-AAA / AAA-999 / AA-9999 / mixed-999.
     * Officer's rules: a group that contains letters never uses 0 or 1 (they are O and I).
     */
    fun applyRules(e: List<Emit>): String {
        if (e.isEmpty()) return ""
        val raw = e.map { ch(it.k) }
        val kinds = when (raw.size) {
            7 -> "LLLDDDD"
            6 -> when {
                raw.subList(3, 6).count { it.isLetter() && it != 'O' } >= 2 -> "DDDLLL"
                raw.subList(0, 3).count { it.isLetter() || it == '0' } == 3 &&
                    raw.subList(0, 3).count { it.isLetter() } >= 2 -> "LLLDDD"
                else -> "???DDD"
            }
            else -> return raw.joinToString("")
        }
        val out = CharArray(raw.size)
        for (i in raw.indices) out[i] = when (kinds[i]) {
            'L' -> ch(argIn(e[i].p, LET))
            'D' -> ch(argIn(e[i].p, DIG))
            else -> raw[i]
        }
        val cut = if (out.size == 7) 3 else {
            val ts = e.map { it.t }
            if (out[0].isLetter() && out[1].isLetter() && (ts[2] - ts[1]) > (ts[3] - ts[2]) + 1) 2 else 3
        }
        for ((lo, hi) in listOf(0 to cut, cut to out.size)) {
            if ((lo until hi).any { out[it].isLetter() }) for (j in lo until hi) {
                if (out[j] == '0') out[j] = 'O'
                if (out[j] == '1') out[j] = 'I'
            }
        }
        return String(out)
    }

    private val shapes = setOf("LLLDDDD", "DDDLLL", "LLDDDD", "LLLDDD", "LDLDDD", "DLLDDD", "LDDDDD")

    /** True when the string has the shape of a Taiwan motorcycle plate. */
    fun plausible(p: String): Boolean = p.map { if (it.isDigit()) 'D' else 'L' }.joinToString("") in shapes

    /**
     * Grey input exactly like training: dark text on a light plate.
     * [argb] are the pixels of the 128x32 crop. Two versions: min(R,G,B) for dark text,
     * and 255 - grey for light text (green electric-scooter plates).
     */
    fun toInputs(argb: IntArray): Pair<FloatArray, FloatArray> {
        val a = FloatArray(argb.size)
        val b = FloatArray(argb.size)
        for (i in argb.indices) {
            val px = argb[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val bl = px and 0xFF
            val mn = min(r, min(g, bl))
            val grey = (0.299f * r + 0.587f * g + 0.114f * bl)
            a[i] = (mn / 255f - 0.5f) / 0.5f
            b[i] = ((255f - grey) / 255f - 0.5f) / 0.5f
        }
        return a to b
    }
}

/** Runs plate_reader.onnx (trained on the officer's ticket photos) on a plate found in the frame. */
class PlateReader(ctx: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        ctx.assets.open("plate_reader.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    )

    data class Result(val plate: String, val conf: Float)

    /**
     * [upright] is the guide-frame image the right way up; [box] is where the text recogniser
     * saw the plate characters. The box is padded the same way as the training crops.
     */
    fun read(upright: Bitmap, box: Rect): Result? {
        val h = box.height().toFloat()
        if (h < 8f) return null
        val x0 = (box.left - 1.2f * h).toInt().coerceAtLeast(0)
        val x1 = (box.right + 1.2f * h).toInt().coerceAtMost(upright.width)
        val y0 = (box.top - 0.45f * h).toInt().coerceAtLeast(0)
        val y1 = (box.bottom + 0.45f * h).toInt().coerceAtMost(upright.height)
        if (x1 - x0 < 16 || y1 - y0 < 8) return null
        return readRegion(upright, x0, y0, x1, y1)
    }

    private fun readRegion(upright: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Result? {
        val cut = Bitmap.createBitmap(upright, x0, y0, x1 - x0, y1 - y0)
        val small = Bitmap.createScaledBitmap(cut, W, H, true)
        val px = IntArray(W * H)
        small.getPixels(px, 0, W, 0, 0, W, H)
        val (dark, light) = PlateDecode.toInputs(px)
        val buf = FloatBuffer.allocate(2 * W * H).apply { put(dark); put(light); rewind() }
        OnnxTensor.createTensor(env, buf, longArrayOf(2, 1, H.toLong(), W.toLong())).use { input ->
            session.run(mapOf("plate" to input)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val out = res[0].value as Array<Array<FloatArray>>  // 2 x NCLS x T
                var best: Result? = null
                for (n in 0 until 2) {
                    val steps = out[n][0].size
                    val flat = FloatArray(PlateDecode.NCLS * steps)
                    for (c in 0 until PlateDecode.NCLS) System.arraycopy(out[n][c], 0, flat, c * steps, steps)
                    val (p, conf) = PlateDecode.decode(flat, steps)
                    if (!PlateDecode.plausible(p)) continue
                    if (best == null || conf > best.conf) best = Result(p, conf)
                }
                return best
            }
        }
    }

    /**
     * Read the plate inside a YOLO plate box. The YOLO box is the characters plus 0.5 char-height
     * left/right and 0.4 above/below; the reader was trained on the characters plus 1.2 / 0.45,
     * so widen it by 0.7 char-heights and 0.05 above/below.
     */
    fun readBox(img: Bitmap, box: android.graphics.RectF): Result? {
        val ch = box.height() / 1.8f
        if (ch < 5f) return null
        val x0 = (box.left - 0.7f * ch).toInt().coerceAtLeast(0)
        val x1 = (box.right + 0.7f * ch).toInt().coerceAtMost(img.width)
        val y0 = (box.top - 0.05f * ch).toInt().coerceAtLeast(0)
        val y1 = (box.bottom + 0.05f * ch).toInt().coerceAtMost(img.height)
        if (x1 - x0 < 16 || y1 - y0 < 8) return null
        return readRegion(img, x0, y0, x1, y1)
    }

    fun close() = session.close()

    companion object {
        const val W = 128
        const val H = 32
    }
}
