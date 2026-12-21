package cc.iwakura.knownfc

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.min

/**
 * La segunda pantalla (la del escaneo): fondo negro plano, trazo crema/naranja, sin adornos.
 * Muestra el estado de la lectura, un anillo fino con la silueta de la tarjeta, el log y una
 * frase hacker que rota. Dibujada entera con Canvas.
 *
 * La dueña fija [phase] según avanza la lectura; [feed] admite bytes del intercambio (se
 * conservan por compatibilidad). En modo [demo] la vista recorre las fases sola.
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

    /** Reemplaza título y log de la fase SEARCHING para lectores que no son contactless. */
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

    /** Progreso 0..1 durante READING. Se ignora en modo demo. */
    var progress = 0f

    private val density = resources.displayMetrics.density
    private val start = now()
    private var phaseStart = start
    private val fed = ArrayDeque<Int>()

    private val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Pulso.bold(context); letterSpacing = 0.08f }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    private fun now() = SystemClock.uptimeMillis()

    /** Bytes reales del intercambio (se guardan; esta versión limpia no los dibuja). */
    fun feed(bytes: ByteArray) {
        synchronized(fed) {
            bytes.forEach { fed.addLast(it.toInt() and 0xff) }
            while (fed.size > 512) fed.removeFirst()
        }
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
        val cy = h * 0.34f
        val accent = accent()

        canvas.drawColor(Pulso.VOID)
        drawReticle(canvas, cx, cy, min(w, h) * 0.26f, t, inPhase, accent)

        // Caja de texto: dos líneas finas, sin relleno especial.
        stroke.color = Pulso.LINE
        stroke.strokeWidth = density
        canvas.drawLine(0f, h * 0.655f, w, h * 0.655f, stroke)
        canvas.drawLine(0f, h * 0.935f, w, h * 0.935f, stroke)

        drawTitle(canvas, cx, h * 0.70f, accent)
        drawPhrase(canvas, h * 0.755f)
        if (phase == Phase.READING) drawProgress(canvas, w, h * 0.785f, accent)
        drawLog(canvas, h * 0.82f, inPhase)
        postInvalidateOnAnimation()
    }

    /** Anillo fino con arco que gira, y la silueta de la tarjeta (esquinas rectas). */
    private fun drawReticle(canvas: Canvas, cx: Float, cy: Float, radius: Float, t: Float, inPhase: Float, accent: Int) {
        stroke.style = Paint.Style.STROKE
        stroke.color = Pulso.LINE
        stroke.strokeWidth = 1.5f * density
        canvas.drawCircle(cx, cy, radius, stroke)

        stroke.color = accent
        stroke.strokeWidth = 2.5f * density
        val spin = t * (if (phase == Phase.READING) 140f else 28f)
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(oval, spin, 40f, false, stroke)
        canvas.drawArc(oval, spin + 180f, 40f, false, stroke)

        // La tarjeta.
        val cardW = radius * 1.45f
        val cardH = cardW * 0.63f
        val top = cy - cardH / 2
        val left = cx - cardW / 2
        stroke.color = if (phase == Phase.SEARCHING) Pulso.MUTED else accent
        stroke.strokeWidth = 2f * density
        canvas.drawRect(left, top, left + cardW, top + cardH, stroke)

        // El chip.
        fill.color = accent
        val chip = cardH * 0.28f
        canvas.drawRect(left + cardW * 0.12f, top + cardH * 0.36f,
            left + cardW * 0.12f + chip * 1.15f, top + cardH * 0.36f + chip, fill)

        // Línea que barre la tarjeta mientras se lee.
        if (phase == Phase.READING || phase == Phase.FOUND) {
            val sweep = top + ((inPhase * 1.4f) % 1f) * cardH
            stroke.color = Pulso.NEON
            stroke.strokeWidth = 1.5f * density
            canvas.drawLine(left, sweep, left + cardW, sweep, stroke)
        }
    }

    private fun drawTitle(canvas: Canvas, cx: Float, y: Float, accent: Int) {
        titlePaint.textSize = 24f * density
        titlePaint.textAlign = Paint.Align.CENTER
        titlePaint.color = accent
        canvas.drawText(title(), cx, y, titlePaint)
    }

    /** Frase hacker que rota, escrita con cursor (una cada [PHRASE_PERIOD] s). */
    private fun drawPhrase(canvas: Canvas, y: Float) {
        val elapsed = (now() - start) / 1000f
        val index = (elapsed / PHRASE_PERIOD).toInt() % PHRASES.size
        val into = elapsed % PHRASE_PERIOD
        val phrase = PHRASES[index]
        val chars = min(phrase.length, (into * 34f).toInt())
        val x = 24f * density
        mono.textSize = 13f * density
        mono.color = Pulso.NEON
        val shown = "> " + phrase.take(chars)
        canvas.drawText(shown, x, y, mono)
        if (chars >= phrase.length && (elapsed * 2.2f).toInt() % 2 == 0) {
            fill.color = Pulso.NEON
            val cx = x + mono.measureText(shown) + 3f * density
            canvas.drawRect(cx, y - 11f * density, cx + 7f * density, y + 2f * density, fill)
        }
    }

    private fun drawProgress(canvas: Canvas, w: Float, y: Float, accent: Int) {
        val blocks = 24
        val margin = 24f * density
        val gap = 3f * density
        val blockW = (w - 2 * margin - gap * (blocks - 1)) / blocks
        val lit = (progress.coerceIn(0f, 1f) * blocks).toInt()
        for (i in 0 until blocks) {
            fill.color = if (i < lit) accent else Pulso.LINE
            val x = margin + i * (blockW + gap)
            canvas.drawRect(x, y, x + blockW, y + 6f * density, fill)
        }
    }

    /** El log de la fase, escrito carácter por carácter, con cursor de bloque. */
    private fun drawLog(canvas: Canvas, top: Float, inPhase: Float) {
        mono.textSize = 13f * density
        val lineH = 20f * density
        var budget = (inPhase * 42f).toInt()
        val x = 24f * density
        val lines = log()
        for ((i, line) in lines.withIndex()) {
            if (budget <= 0) break
            val shown = line.take(budget)
            budget -= line.length + 6
            val last = budget <= 0 || i == lines.lastIndex
            mono.color = if (last) Pulso.TEXT else Pulso.MUTED
            val y = top + i * lineH
            canvas.drawText(shown, x, y, mono)
            if (last && (inPhase * 2.5f).toInt() % 2 == 0) {
                fill.color = Pulso.TEXT
                val cursor = x + mono.measureText(shown) + 3f * density
                canvas.drawRect(cursor, y - 11f * density, cursor + 8f * density, y + 2f * density, fill)
            }
        }
        if (demo) {
            mono.color = Pulso.AMBER
            mono.textSize = 11f * density
            canvas.drawText("// DEMOSTRACIÓN · EL LECTOR AÚN NO ESTÁ DISPONIBLE", x, height * 0.925f, mono)
        }
    }

    private companion object {
        const val PHRASE_PERIOD = 3.4f
        /** Frases que rotan en la pantalla de escaneo. */
        val PHRASES = listOf(
            "HACK THE WORLD",
            "DON'T PANIC, I'M HERE",
            "TRUST NO CODE",
            "READ BETWEEN THE BYTES",
            "FOLLOW THE SIGNAL",
            "NO LOCK IS FOREVER",
            "EVERY CHIP TELLS A STORY",
            "STAY QUIET, STAY CURIOUS",
        )
    }
}
