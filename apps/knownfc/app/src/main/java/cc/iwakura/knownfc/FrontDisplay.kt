package cc.iwakura.knownfc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.Log
import cc.iwakura.total3.posil.FrontPanel
import java.io.FileOutputStream
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.math.sin

/**
 * Animates the customer-facing display while the reader works: the same language as [ScanView]
 * in 378 × 172. Each frame is one whole write to the panel's device node, from its own thread.
 * If the node cannot be written (the system image decides), it stops after the first attempt.
 */
class FrontDisplay(context: Context, private val phase: () -> ScanView.Phase) {
    private val w = FrontPanel.HEIGHT.toFloat() // landscape drawing space
    private val h = FrontPanel.WIDTH.toFloat()
    private val bitmap = Bitmap.createBitmap(FrontPanel.WIDTH, FrontPanel.HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val pixels = IntArray(FrontPanel.WIDTH * FrontPanel.HEIGHT)
    private val frame = ByteArray(FrontPanel.FRAME_BYTES)
    private val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textSize = 11f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Pulso.bold(context); letterSpacing = 0.08f }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint()
    private val oval = RectF()
    @Volatile private var running = false
    private var worker: Thread? = null

    /** Why the panel could not be written, once known; `null` while it works or before trying. */
    @Volatile var failure: String? = null
        private set

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "front-display") {
            val began = SystemClock.uptimeMillis()
            var frames = 0
            var writeMs = 0L
            try {
                while (running) {
                    val started = SystemClock.uptimeMillis()
                    draw((started - began) / 1000f, phase())
                    writeMs += write()
                    frames++
                    // The panel's refresh limit is not known: never ask for more than ~12 frames a second.
                    val spare = 80 - (SystemClock.uptimeMillis() - started)
                    if (spare > 0) Thread.sleep(spare)
                }
                drawIdle()
                write()
            } catch (e: IOException) {
                failure = e.message ?: e.toString()
                Log.w(TAG, "front display unavailable: $failure")
            } catch (_: InterruptedException) {
            }
            val seconds = (SystemClock.uptimeMillis() - began) / 1000f
            if (frames > 0) Log.i(TAG, "front display: $frames frames in ${"%.1f".format(seconds)} s, ${writeMs / frames} ms per write")
        }
    }

    fun stop() {
        running = false
        worker = null
    }

    /** One whole frame in a single write, as the driver requires. Returns the milliseconds it took. */
    private fun write(): Long {
        bitmap.getPixels(pixels, 0, FrontPanel.WIDTH, 0, 0, FrontPanel.WIDTH, FrontPanel.HEIGHT)
        FrontPanel.pack(pixels, frame)
        val started = SystemClock.uptimeMillis()
        FileOutputStream(FrontPanel.NODE).use { it.write(frame) }
        return SystemClock.uptimeMillis() - started
    }

    private fun landscape(block: () -> Unit) {
        canvas.save()
        canvas.translate(0f, FrontPanel.HEIGHT.toFloat())
        canvas.rotate(-90f)
        block()
        canvas.restore()
    }

    private fun noise(a: Int, b: Int): Int {
        var x = a * 374761393 + b * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return (x xor (x ushr 16)) and 0xff
    }

    private fun draw(t: Float, phase: ScanView.Phase) = landscape {
        val busy = phase == ScanView.Phase.READING || phase == ScanView.Phase.FOUND
        val accent = when (phase) {
            ScanView.Phase.FOUND, ScanView.Phase.READING -> Pulso.NEON
            ScanView.Phase.FAILED -> Pulso.AMBER
            else -> Pulso.CYAN
        }
        canvas.drawColor(Pulso.VOID)

        // Byte stream.
        val cellW = 21f
        val cellH = 14f
        for (c in 0..(w / cellW).toInt()) {
            val offset = t * (1.5f + noise(c, 7) % 5) * (if (busy) 2.4f else 1f)
            val base = offset.toInt()
            for (r in 0..(h / cellH).toInt() + 1) {
                val key = r - base
                val roll = noise(key, c + 91)
                mono.color = if (roll < (if (busy) 40 else 14)) accent else Pulso.LINE
                canvas.drawText(HEX[noise(c, key)], c * cellW + 2f, r * cellH + (offset % 1f) * cellH - 3f, mono)
            }
        }

        // Reticle on the left.
        val cx = 86f
        val cy = h / 2
        val radius = 56f
        fill.color = Pulso.VOID
        canvas.drawCircle(cx, cy, radius + 12f, fill)
        stroke.color = accent
        stroke.strokeWidth = 4f
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
        val spin = t * (if (busy) 200f else 60f)
        for (i in 0 until 4) canvas.drawArc(oval, spin + i * 90f, 50f, false, stroke)
        stroke.strokeWidth = 2f
        canvas.drawCircle(cx, cy, radius * 0.68f * (1f + 0.06f * sin(t * 3.2f)), stroke)
        val life = (t * 0.9f) % 1f
        stroke.alpha = (255 * (1 - life)).toInt()
        canvas.drawCircle(cx, cy, radius * (0.2f + life * 0.5f), stroke)
        stroke.alpha = 255
        fill.color = accent
        canvas.drawCircle(cx, cy, 5f, fill)

        // Phase on the right.
        fill.color = Pulso.VOID
        canvas.drawRect(162f, 44f, w, 132f, fill)
        stroke.strokeWidth = 2f
        canvas.drawLine(162f, 44f, w, 44f, stroke)
        canvas.drawLine(162f, 132f, w, 132f, stroke)
        title.color = Pulso.MUTED
        title.textSize = 15f
        canvas.drawText("SIGINT", 174f, 68f, title)
        val words = phase.title
        title.textSize = 30f
        while (title.measureText(words) > w - 184f && title.textSize > 14f) title.textSize -= 1f
        title.color = if (accent == Pulso.NEON) Pulso.CYAN else Pulso.NEON
        canvas.drawText(words, 176f, 105f, title)
        title.color = accent
        canvas.drawText(words, 174f, 103f, title)
        // Activity bar.
        val blocks = 14
        val lit = ((t * (if (busy) 14f else 5f)).toInt() % (blocks + 1))
        for (i in 0 until blocks) {
            fill.color = if (i < lit) accent else Pulso.LINE
            canvas.drawRect(174f + i * 14f, 116f, 184f + i * 14f, 122f, fill)
        }
    }

    /** What is left on the panel when the reader is not in use. */
    private fun drawIdle() = landscape {
        canvas.drawColor(Pulso.VOID)
        title.textAlign = Paint.Align.CENTER
        title.textSize = 56f
        title.color = Pulso.CYAN
        canvas.drawText("SIGINT", w / 2 + 3f, h / 2 + 21f, title)
        title.color = Pulso.NEON
        canvas.drawText("SIGINT", w / 2, h / 2 + 18f, title)
        title.textAlign = Paint.Align.LEFT
        stroke.color = Pulso.LINE
        stroke.strokeWidth = 2f
        canvas.drawLine(40f, h / 2 + 40f, w - 40f, h / 2 + 40f, stroke)
    }

    private companion object {
        const val TAG = "knownfc"
        val HEX = Array(256) { "%02X".format(it) }
    }
}
