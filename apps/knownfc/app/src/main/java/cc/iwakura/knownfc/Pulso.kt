package cc.iwakura.knownfc

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.widget.TextView

/**
 * The "Pulso" look shared with the desktop app (knowNFC src/pulso.css): its palette and typeface,
 * drawn here with hard edges and cut corners instead of rounded ones.
 */
object Pulso {
    val VOID = Color.parseColor("#0a0c18")
    val PANEL = Color.parseColor("#11142a")
    val RAISED = Color.parseColor("#181c38")
    val LINE = Color.parseColor("#2a2f52")
    val LINE_DIM = Color.parseColor("#1a1d38")
    val TEXT = Color.parseColor("#eef1fb")
    val MUTED = Color.parseColor("#7d84ad")
    val FAINT = Color.parseColor("#494f78")
    val NEON = Color.parseColor("#ff2f92")
    val NEON_DIM = Color.parseColor("#7a1f52")
    val CYAN = Color.parseColor("#4fe3dc")
    val AMBER = Color.parseColor("#e8a33d")
    val DANGER = Color.parseColor("#ff4b4b")

    private var regular: Typeface? = null
    private var semibold: Typeface? = null
    private var bold: Typeface? = null

    fun regular(context: Context) = regular ?: context.resources.getFont(R.font.chakra_petch_regular).also { regular = it }
    fun semibold(context: Context) = semibold ?: context.resources.getFont(R.font.chakra_petch_semibold).also { semibold = it }
    fun bold(context: Context) = bold ?: context.resources.getFont(R.font.chakra_petch_bold).also { bold = it }

    enum class Weight { REGULAR, SEMIBOLD, BOLD, MONO }

    fun text(context: Context, value: String, size: Float, color: Int, weight: Weight = Weight.REGULAR, spacing: Float = 0f) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            letterSpacing = spacing
            includeFontPadding = false
            typeface = when (weight) {
                Weight.REGULAR -> regular(context)
                Weight.SEMIBOLD -> semibold(context)
                Weight.BOLD -> bold(context)
                Weight.MONO -> Typeface.MONOSPACE
            }
        }

    /** A title with a cyan ghost offset behind it, like a misregistered print. */
    fun glitch(view: TextView, density: Float) {
        view.setShadowLayer(0.01f, 2.5f * density, 1.5f * density, CYAN)
    }
}

/**
 * A plate with its top-right and bottom-left corners cut at 45 degrees, a hairline border and an
 * accent bar down the upper left edge. `solid` fills the whole plate with the accent (buttons).
 */
class CutPlate(
    private val density: Float,
    private val fill: Int,
    private val edge: Int,
    private val accent: Int? = null,
    private val cut: Float = 14f,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val c = cut * density
        val half = density / 2f
        path.reset()
        path.moveTo(half, half)
        path.lineTo(w - c, half)
        path.lineTo(w - half, c)
        path.lineTo(w - half, h - half)
        path.lineTo(c, h - half)
        path.lineTo(half, h - c)
        path.close()

        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = edge
        canvas.drawPath(path, paint)

        if (accent != null) {
            paint.style = Paint.Style.FILL
            paint.color = accent
            canvas.drawRect(0f, 0f, 3f * density, minOf(h - c, 34f * density), paint)
            // A tick that follows the cut corner.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            canvas.drawLine(w - c - 10f * density, half, w - c, half, paint)
            canvas.drawLine(w - c, half, w - half, c, paint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The screen background: a faint square grid over the void colour. */
class GridBackdrop(private val density: Float) : Drawable() {
    private val paint = Paint().apply { color = Pulso.LINE_DIM; strokeWidth = 1f }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(Pulso.VOID)
        val step = 28f * density
        var x = step
        while (x < bounds.width()) { canvas.drawLine(x, 0f, x, bounds.height().toFloat(), paint); x += step }
        var y = step
        while (y < bounds.height()) { canvas.drawLine(0f, y, bounds.width().toFloat(), y, paint); y += step }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
