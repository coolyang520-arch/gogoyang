package com.gogoyang.plates

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Turning YOLO's raw output into plate boxes; free of Android classes so it can be unit-tested. */
object PlateDetect {
    const val SIZE = 320

    /** A box in source-image pixels. */
    data class Box(val score: Float, val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        val cx get() = (x0 + x1) / 2
        val cy get() = (y0 + y1) / 2
    }

    /**
     * [out] is YOLO's 1 x 5 x N output flattened ([row][anchor]): cx, cy, w, h, score in the
     * 320x320 letterboxed image. [scale], [padX], [padY] describe that letterbox.
     */
    fun parse(out: FloatArray, n: Int, scale: Float, padX: Float, padY: Float, thr: Float = 0.25f): List<Box> {
        val all = ArrayList<Box>()
        for (i in 0 until n) {
            val sc = out[4 * n + i]
            if (sc <= thr) continue
            val cx = out[i]; val cy = out[n + i]; val w = out[2 * n + i]; val h = out[3 * n + i]
            all.add(Box(sc, (cx - w / 2 - padX) / scale, (cy - h / 2 - padY) / scale,
                (cx + w / 2 - padX) / scale, (cy + h / 2 - padY) / scale))
        }
        all.sortByDescending { it.score }
        val keep = ArrayList<Box>()
        for (b in all) if (keep.all { iou(it, b) < 0.5f }) keep.add(b)
        return keep
    }

    fun iou(a: Box, b: Box): Float {
        val ix = max(0f, min(a.x1, b.x1) - max(a.x0, b.x0))
        val iy = max(0f, min(a.y1, b.y1) - max(a.y0, b.y0))
        val i = ix * iy
        val u = (a.x1 - a.x0) * (a.y1 - a.y0) + (b.x1 - b.x0) * (b.y1 - b.y0) - i
        return i / (u + 1e-9f)
    }

    /** Letterbox geometry used by Ultralytics: keep aspect ratio, centre, pad with grey 114. */
    fun letterbox(w: Int, h: Int): Triple<Float, Int, Int> {
        val r = SIZE.toFloat() / max(w, h)
        val nw = (w * r).roundToInt(); val nh = (h * r).roundToInt()
        return Triple(r, (SIZE - nw) / 2, (SIZE - nh) / 2)
    }
}

/** YOLO plate detector (plate_detector.onnx, trained on the officer's ticket photos). */
class PlateDetector(ctx: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        ctx.assets.open("plate_detector.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    )
    private val inputName = session.inputNames.first()
    private val canvasBmp = Bitmap.createBitmap(PlateDetect.SIZE, PlateDetect.SIZE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(canvasBmp)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val px = IntArray(PlateDetect.SIZE * PlateDetect.SIZE)

    fun detect(img: Bitmap): List<PlateDetect.Box> {
        val (r, padX, padY) = PlateDetect.letterbox(img.width, img.height)
        val nw = (img.width * r).roundToInt(); val nh = (img.height * r).roundToInt()
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(img, null, RectF(padX.toFloat(), padY.toFloat(), (padX + nw).toFloat(), (padY + nh).toFloat()), paint)
        canvasBmp.getPixels(px, 0, PlateDetect.SIZE, 0, 0, PlateDetect.SIZE, PlateDetect.SIZE)
        val plane = PlateDetect.SIZE * PlateDetect.SIZE
        val buf = FloatBuffer.allocate(3 * plane)
        val arr = buf.array()
        for (i in 0 until plane) {
            val p = px[i]
            arr[i] = ((p shr 16) and 0xFF) / 255f
            arr[plane + i] = ((p shr 8) and 0xFF) / 255f
            arr[2 * plane + i] = (p and 0xFF) / 255f
        }
        OnnxTensor.createTensor(env, buf, longArrayOf(1, 3, PlateDetect.SIZE.toLong(), PlateDetect.SIZE.toLong())).use { input ->
            session.run(mapOf(inputName to input)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val out = (res[0].value as Array<Array<FloatArray>>)[0]  // 5 x N
                val n = out[0].size
                val flat = FloatArray(5 * n)
                for (k in 0 until 5) System.arraycopy(out[k], 0, flat, k * n, n)
                return PlateDetect.parse(flat, n, r, padX.toFloat(), padY.toFloat())
            }
        }
    }

    fun close() = session.close()
}
