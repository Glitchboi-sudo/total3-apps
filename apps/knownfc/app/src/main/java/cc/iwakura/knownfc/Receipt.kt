package cc.iwakura.knownfc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import cc.iwakura.total3.posil.Printer
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Draws a card (the JSON the core produces) as a receipt for the thermal printer: black on
 * white, 384 dots wide, any height. The printer has no fonts, so the receipt is an image.
 * Text is never smaller than 20 px; smaller is hard to read on this paper.
 */
class Receipt(private val context: Context) {
    private val width = Printer.WIDTH
    private val bitmap = Bitmap.createBitmap(width, MAX_HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
    private val line = Paint().apply { color = Color.BLACK }
    private var y = 12f

    private fun paint(size: Float, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = size
        typeface = face
    }

    private val title = paint(44f, Pulso.bold(context))
    private val heading = paint(30f, Pulso.bold(context))
    private val strong = paint(24f, Pulso.semibold(context))
    private val body = paint(22f, Pulso.regular(context))
    private val mono = paint(22f, Typeface.MONOSPACE)
    private val small = paint(20f, Pulso.regular(context))

    private fun text(value: String, paint: TextPaint, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, maxWidth: Int = width, x: Float = 0f) {
        if (value.isEmpty()) return
        val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, maxWidth).setAlignment(align).build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        y += layout.height
    }

    private fun gap(pixels: Float) { y += pixels }

    private fun rule(thickness: Float = 2f) {
        canvas.drawRect(0f, y, width.toFloat(), y + thickness, line)
        y += thickness
    }

    private fun dashes() {
        var x = 0f
        while (x < width) { canvas.drawRect(x, y, x + 8f, y + 2f, line); x += 14f }
        y += 2f
    }

    /** Left text and right text on one baseline; the left wraps in the space the right leaves. */
    private fun split(left: String, leftPaint: TextPaint, right: String, rightPaint: TextPaint) {
        val rightWidth = rightPaint.measureText(right)
        val top = y
        canvas.drawText(right, width - rightWidth, y - rightPaint.fontMetrics.ascent, rightPaint)
        text(left, leftPaint, maxWidth = (width - rightWidth - 12f).toInt().coerceAtLeast(120))
        y = maxOf(y, top + rightPaint.fontSpacing)
    }

    private fun section(section: JSONObject) {
        val rows = section.getJSONArray("rows")
        gap(18f)
        text(section.getString("title").uppercase(), strong)
        gap(4f)
        rule()
        gap(8f)
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            when (section.getString("layout")) {
                "ledger" -> {
                    split(row.getString(0).ifEmpty { "Movimiento" }, strong, row.getString(2), heading)
                    split(row.getString(1), small, row.getString(3), small)
                }
                "pairs" -> split(row.getString(0), body, row.getString(1), mono)
                "notes" -> text(row.getString(0), small)
                else -> {
                    text(row.getString(0).uppercase(), small)
                    val value = row.getString(1)
                    val hex = value.length >= 8 && value.all { it.isDigit() || it in 'A'..'F' || it == ' ' }
                    text(value, if (hex) mono else strong)
                }
            }
            if (i < rows.length() - 1) { gap(8f); dashes(); gap(8f) }
        }
    }

    fun draw(card: JSONObject, appName: String, version: String): Bitmap {
        text(appName.uppercase(), title, Layout.Alignment.ALIGN_CENTER)
        text("LECTOR DE TARJETAS", small, Layout.Alignment.ALIGN_CENTER)
        gap(10f)
        rule(4f)
        gap(14f)
        // "Product · Network" goes on two lines, as on screen.
        card.getString("title").split(" · ", limit = 2).forEachIndexed { index, part ->
            text(part.uppercase(), if (index == 0) heading else strong)
        }
        text(card.optString("subtitle"), small)
        gap(10f)
        text("UID", small)
        text(card.optString("uid").ifEmpty { "sin identificador" }, mono)
        gap(6f)
        text(if (card.getBoolean("complete")) "LECTURA COMPLETA" else "LECTURA PARCIAL", strong)

        val sections = card.getJSONArray("sections")
        for (i in 0 until sections.length()) {
            if (y > MAX_HEIGHT - 400) {
                gap(12f)
                text("(ticket recortado)", small)
                break
            }
            section(sections.getJSONObject(i))
        }

        gap(20f)
        rule(4f)
        gap(8f)
        text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()), mono, Layout.Alignment.ALIGN_CENTER)
        text("$appName v$version", small, Layout.Alignment.ALIGN_CENTER)
        // Blank paper after the last line, so it clears the tear bar together with the printer's own feed.
        gap(BOTTOM_MARGIN)
        return Bitmap.createBitmap(bitmap, 0, 0, width, y.toInt().coerceIn(1, MAX_HEIGHT))
    }

    companion object {
        /** About 37 cm of paper at 8 dots per millimetre. */
        const val MAX_HEIGHT = 3000
        /** In dots, 8 per millimetre: 20 mm. */
        const val BOTTOM_MARGIN = 160f

        /** The receipt as printer lines (48 bytes each). */
        fun raster(receipt: Bitmap): ByteArray {
            val pixels = IntArray(receipt.width * receipt.height)
            receipt.getPixels(pixels, 0, receipt.width, 0, 0, receipt.width, receipt.height)
            return Printer.pack(pixels, receipt.width, receipt.height)
        }
    }
}
