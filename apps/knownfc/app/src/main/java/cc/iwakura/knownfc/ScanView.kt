package cc.iwakura.knownfc

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The screen shown while the reader works: a stream of bytes, a reticle where the card goes, the
 * carrier as a waveform and a log that types itself. Drawn entirely with Canvas.
 *
 * The owner sets [phase] as the read advances and may [feed] the bytes being exchanged, which
 * then appear in the stream. In [demo] mode the view cycles through the phases on its own.
 */
class ScanView(context: Context) : View(context) {
    enum class Phase(val title: String, val log: List<String>) {
        SEARCHING("ACERCA LA TARJETA", listOf(
            "> campo activo · 13.56 MHz", "> sondeo ISO 14443-A", "> sondeo ISO 14443-B", "> esperando portadora…")),
        FOUND("TARJETA DETECTADA", listOf("> respuesta al sondeo", "> anticolisión completa", "> canal abierto")),
        READING("LEYENDO", listOf(
            "> seleccionando aplicación", "> leyendo directorio", "> leyendo registros", "> verificando respuestas")),
        DONE("LECTURA COMPLETA", listOf("> canal cerrado", "> campo apagado", "> captura lista")),
        FAILED("SIN LECTURA", listOf("> el lector no respondió")),
    }

    var demo = false

    /** Replaces the title and the log lines of the SEARCHING phase, for readers other than the contactless one. */
    var searchingTitle: String? = null
    var searchingLog: List<String>? = null

    private fun title() = searchingTitle?.takeIf { phase == Phase.SEARCHING } ?: phase.title
    private fun log() = searchingLog?.takeIf { phase == Phase.SEARCHING } ?: phase.log
    var phase = Phase.SEARCHING
        set(value) {
            if (field != value) {
                field = value
                phaseStart = now()
            }
        }

    /** Progress of the read, 0..1, shown while [phase] is READING. Ignored in demo mode. */
    var progress = 0f

    private val density = resources.displayMetrics.density
    private val start = now()
    private var phaseStart = start
    private val fed = ArrayDeque<Int>()

    private val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Pulso.bold(context); letterSpacing = 0.1f }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()
    private var wave = FloatArray(0)
    private val lines = Paint()

    private fun now() = SystemClock.uptimeMillis()

    /** Shows real bytes of the exchange in the stream (pass only what may be displayed). */
    fun feed(bytes: ByteArray) {
        synchronized(fed) {
            bytes.forEach { fed.addLast(it.toInt() and 0xff) }
            while (fed.size > 512) fed.removeFirst()
        }
    }

    /** A stable pseudo-random value in 0..255 for a cell, so the stream does not flicker. */
    private fun noise(a: Int, b: Int): Int {
        var h = a * 374761393 + b * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return (h xor (h ushr 16)) and 0xff
    }

    private fun accent() = when (phase) {
        Phase.SEARCHING -> Pulso.CYAN
        Phase.FOUND, Phase.READING -> Pulso.NEON
        Phase.DONE -> Pulso.CYAN
        Phase.FAILED -> Pulso.AMBER
    }

    override fun onDraw(canvas: Canvas) {
        val t = (now() - start) / 1000f
        var inPhase = (now() - phaseStart) / 1000f
        if (demo) {
            val limit = when (phase) { Phase.SEARCHING -> 3.6f; Phase.FOUND -> 0.9f; Phase.READING -> 3.4f; else -> 1.8f }
            if (inPhase > limit) {
                phase = when (phase) {
                    Phase.SEARCHING -> Phase.FOUND
                    Phase.FOUND -> Phase.READING
                    Phase.READING -> Phase.DONE
                    else -> Phase.SEARCHING
                }
                inPhase = 0f
            }
            if (phase == Phase.READING) progress = min(1f, inPhase / 3.2f)
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2
        val cy = h * 0.36f
        val accent = accent()

        drawStream(canvas, w, h, t)
        drawReticle(canvas, cx, cy, min(w, h) * 0.30f, t, inPhase, accent)
        drawWave(canvas, w, cy + min(w, h) * 0.44f, t, accent)
        fill.color = Pulso.VOID
        fill.alpha = 225
        canvas.drawRect(0f, h * 0.655f, w, h * 0.905f, fill)
        fill.alpha = 255
        stroke.color = accent
        stroke.strokeWidth = density
        canvas.drawLine(0f, h * 0.655f, w, h * 0.655f, stroke)
        canvas.drawLine(0f, h * 0.905f, w, h * 0.905f, stroke)
        drawTitle(canvas, cx, h * 0.70f, t, accent)
        if (phase == Phase.READING) drawProgress(canvas, w, h * 0.735f, accent)
        drawLog(canvas, h * 0.79f, inPhase)
        drawScanlines(canvas, w, h, t)

        // A flash when the card answers.
        if (phase == Phase.FOUND && inPhase < 0.35f) {
            fill.color = Pulso.TEXT
            fill.alpha = (120 * (1 - inPhase / 0.35f)).toInt()
            canvas.drawRect(0f, 0f, w, h, fill)
        }
        postInvalidateOnAnimation()
    }

    /** Columns of hexadecimal scrolling down at different speeds; fed bytes show up highlighted. */
    private fun drawStream(canvas: Canvas, w: Float, h: Float, t: Float) {
        mono.textSize = 12f * density
        val cellW = 27f * density
        val cellH = 19f * density
        val columns = (w / cellW).toInt() + 1
        val rows = (h / cellH).toInt() + 2
        val busy = phase == Phase.READING || phase == Phase.FOUND
        val live = synchronized(fed) { fed.toIntArray() }
        for (c in 0 until columns) {
            val speed = (1.5f + noise(c, 7) % 5) * (if (busy) 2.4f else 1f)
            val offset = t * speed
            val shift = (offset % 1f) * cellH
            val base = offset.toInt()
            for (r in 0 until rows) {
                val key = r - base
                val value = noise(c, key)
                val roll = noise(key, c + 91)
                val lit = roll < (if (busy) 34 else 12)
                val shown = if (lit && live.isNotEmpty()) live[abs(c * 31 + key) % live.size] else value
                mono.color = when {
                    lit && busy -> Pulso.NEON
                    lit -> Pulso.CYAN
                    roll > 200 -> Pulso.FAINT
                    else -> Pulso.LINE
                }
                canvas.drawText(HEX[shown], c * cellW + 4 * density, r * cellH + shift - cellH * 0.3f, mono)
            }
        }
    }

    /** Where the card goes: rotating arcs, a breathing ring, pings going out, a card outline coming in. */
    private fun drawReticle(canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float, inPhase: Float, accent: Int) {
        // Clear the stream behind it so the figure reads.
        fill.color = Pulso.VOID
        fill.alpha = 215
        canvas.drawCircle(cx, cy, radius * 1.32f, fill)
        fill.alpha = 255

        stroke.color = accent
        if (phase == Phase.SEARCHING || phase == Phase.READING) {
            for (i in 0 until 3) {
                val life = ((t * 0.8f + i / 3f) % 1f)
                stroke.strokeWidth = 1.5f * density
                stroke.alpha = (150 * (1 - life)).toInt()
                canvas.drawCircle(cx, cy, radius * (0.45f + life * 0.85f), stroke)
            }
        }
        stroke.alpha = 255
        stroke.strokeWidth = 3f * density
        oval.set(cx - radius * 1.2f, cy - radius * 1.2f, cx + radius * 1.2f, cy + radius * 1.2f)
        val spin = t * (if (phase == Phase.READING) 160f else 48f)
        for (i in 0 until 4) canvas.drawArc(oval, spin + i * 90f, 52f, false, stroke)
        stroke.strokeWidth = 1f * density
        stroke.color = Pulso.MUTED
        oval.inset(radius * 0.12f, radius * 0.12f)
        for (i in 0 until 12) canvas.drawArc(oval, -spin * 0.6f + i * 30f, 14f, false, stroke)

        stroke.color = accent
        stroke.strokeWidth = 2f * density
        val breath = 1f + 0.04f * sin(t * 3.2f)
        canvas.drawCircle(cx, cy, radius * 0.92f * breath, stroke)
        // Crosshair ticks.
        for (i in 0 until 4) {
            canvas.save()
            canvas.rotate(i * 90f, cx, cy)
            canvas.drawLine(cx, cy - radius * 1.02f, cx, cy - radius * 0.82f, stroke)
            canvas.restore()
        }

        // The card: slides in while searching, locks in place once found.
        val approach = if (phase == Phase.SEARCHING) 0.5f + 0.5f * sin(t * 1.7f) else 0f
        val cardW = radius * 1.15f
        val cardH = cardW * 0.63f
        val top = cy - cardH / 2 - approach * radius * 0.28f
        val left = cx - cardW / 2
        val cut = cardH * 0.2f
        path.reset()
        path.moveTo(left, top)
        path.lineTo(left + cardW - cut, top)
        path.lineTo(left + cardW, top + cut)
        path.lineTo(left + cardW, top + cardH)
        path.lineTo(left + cut, top + cardH)
        path.lineTo(left, top + cardH - cut)
        path.close()
        fill.color = Pulso.PANEL
        canvas.drawPath(path, fill)
        stroke.color = if (phase == Phase.SEARCHING) Pulso.TEXT else accent
        stroke.alpha = if (phase == Phase.SEARCHING) (120 + 135 * (1 - approach)).toInt() else 255
        stroke.strokeWidth = 2f * density
        canvas.drawPath(path, stroke)
        stroke.alpha = 255
        // Chip contacts.
        stroke.strokeWidth = 1.5f * density
        val chip = cardH * 0.3f
        canvas.drawRect(left + cardW * 0.14f, top + cardH * 0.34f, left + cardW * 0.14f + chip * 1.2f, top + cardH * 0.34f + chip, stroke)
        // A line sweeping the card while it is read.
        if (phase == Phase.READING || phase == Phase.FOUND) {
            val sweep = top + ((inPhase * 1.6f) % 1f) * cardH
            stroke.color = Pulso.CYAN
            canvas.drawLine(left, sweep, left + cardW, sweep, stroke)
        }
    }

    /** The carrier: quiet while searching, loud and modulated while data moves. */
    private fun drawWave(canvas: Canvas, w: Float, y: Float, t: Float, accent: Int) {
        val amplitude = density * when (phase) {
            Phase.SEARCHING -> 7f
            Phase.FOUND -> 18f
            Phase.READING -> 15f
            else -> 3f
        }
        val step = 4f * density
        val points = (w / step).toInt() + 2
        if (wave.size < points * 4) wave = FloatArray(points * 4)
        var previous = y
        for (i in 0 until points) {
            val x = i * step
            val k = x / w
            val envelope = sin(k * PI).toFloat()
            val data = if (phase == Phase.READING) (if (noise((x / (14 * density)).toInt(), (t * 9).toInt()) > 128) 1f else 0.35f) else 1f
            val v = y + sin(k * 46f + t * 14f) * amplitude * envelope * data
            wave[i * 4] = x - step
            wave[i * 4 + 1] = previous
            wave[i * 4 + 2] = x
            wave[i * 4 + 3] = v
            previous = v
        }
        stroke.color = accent
        stroke.alpha = 220
        stroke.strokeWidth = 1.5f * density
        canvas.drawLines(wave, 0, points * 4, stroke)
        stroke.alpha = 255
    }

    /** The phase in large type, with a ghost that jumps sideways now and then. */
    private fun drawTitle(canvas: Canvas, cx: Float, y: Float, t: Float, accent: Int) {
        titlePaint.textSize = 26f * density
        titlePaint.textAlign = Paint.Align.CENTER
        val text = title()
        val twitch = noise((t * 12).toInt(), 3)
        val jump = if (twitch > 232) (twitch - 232) * 0.5f * density else 0f
        titlePaint.color = if (accent == Pulso.NEON) Pulso.CYAN else Pulso.NEON
        titlePaint.alpha = 170
        canvas.drawText(text, cx + 2.5f * density + jump, y + 1.5f * density, titlePaint)
        titlePaint.color = accent
        titlePaint.alpha = 255
        canvas.drawText(text, cx - jump, y, titlePaint)
    }

    private fun drawProgress(canvas: Canvas, w: Float, y: Float, accent: Int) {
        val blocks = 24
        val margin = 40f * density
        val gap = 3f * density
        val blockW = (w - 2 * margin - gap * (blocks - 1)) / blocks
        val lit = (progress.coerceIn(0f, 1f) * blocks).toInt()
        for (i in 0 until blocks) {
            fill.color = if (i < lit) accent else Pulso.LINE
            val x = margin + i * (blockW + gap)
            canvas.drawRect(x, y, x + blockW, y + 7f * density, fill)
        }
    }

    /** The log of the current phase, typed out one character at a time, with a block cursor. */
    private fun drawLog(canvas: Canvas, top: Float, inPhase: Float) {
        mono.textSize = 13f * density
        val lineH = 20f * density
        var budget = (inPhase * 42f).toInt()
        val x = 28f * density
        val log = log()
        for ((i, line) in log.withIndex()) {
            if (budget <= 0) break
            val shown = line.take(budget)
            budget -= line.length + 6
            val last = budget <= 0 || i == log.lastIndex
            mono.color = if (last) Pulso.TEXT else Pulso.MUTED
            val y = top + i * lineH
            canvas.drawText(shown, x, y, mono)
            if (last && (inPhase * 2.5f).toInt() % 2 == 0) {
                fill.color = Pulso.TEXT
                val cursor = x + mono.measureText(shown) + 3 * density
                canvas.drawRect(cursor, y - 11f * density, cursor + 8f * density, y + 2f * density, fill)
            }
        }
        if (demo) {
            mono.color = Pulso.AMBER
            mono.textSize = 11f * density
            canvas.drawText("// DEMOSTRACIÓN · EL LECTOR AÚN NO ESTÁ DISPONIBLE", x, height * 0.893f, mono)
        }
    }

    /** Faint horizontal lines and one bright band drifting down, like a tube display. */
    private fun drawScanlines(canvas: Canvas, w: Float, h: Float, t: Float) {
        if (lines.shader == null) {
            val pitch = (4f * density).toInt().coerceAtLeast(2)
            val tile = android.graphics.Bitmap.createBitmap(1, pitch, android.graphics.Bitmap.Config.ARGB_8888)
            for (row in 0 until max(1, density.toInt())) tile.setPixel(0, row, (60 shl 24) or (Pulso.VOID and 0xffffff))
            lines.shader = android.graphics.BitmapShader(tile, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
        }
        canvas.drawRect(0f, 0f, w, h, lines)
        val band = (t * 0.22f % 1f) * (h + 80 * density) - 40 * density
        fill.color = Pulso.CYAN
        fill.alpha = 14
        canvas.drawRect(0f, band, w, band + 40f * density, fill)
        fill.alpha = 255
    }

    private companion object {
        val HEX = Array(256) { "%02X".format(it) }
    }
}
