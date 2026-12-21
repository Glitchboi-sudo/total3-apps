package cc.iwakura.knownfc

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.widget.TextView

/**
 * Tema activo de Sigint (referencia actual: git.symlinx.net/daccfiles, .config/browser_stuff:
 * esquinas rectas, sin adornos). Los colores salen de [Theme] → [Themes]; cambiar de tema es
 * [use], y todo el UI lee estas propiedades. Los nombres se conservan para no tocar el resto.
 */
object Pulso {
    @Volatile
    var theme: Theme = Themes.DEFAULT
        private set

    /** Sets the palette for every color read after this call (callers re-render their screen). */
    fun use(theme: Theme) {
        this.theme = theme
    }

    val VOID get() = theme.void
    val PANEL get() = theme.panel
    val RAISED get() = theme.raised
    val LINE get() = theme.line
    val LINE_DIM get() = theme.lineDim
    val TEXT get() = theme.text
    val MUTED get() = theme.muted
    val FAINT get() = theme.faint
    val NEON get() = theme.neon        // acento principal
    val NEON_DIM get() = theme.neonDim
    val CYAN get() = theme.cyan        // acento secundario
    val AMBER get() = theme.amber      // aviso
    val DANGER get() = theme.danger    // error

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

    /** Limpio: sin sombra/duplicado tipo glitch. Se conserva la llamada por compatibilidad. */
    fun glitch(view: TextView, density: Float) {
        view.setShadowLayer(0f, 0f, 0f, 0)
    }
}

/**
 * Plato rectangular de esquinas rectas: relleno plano + borde de 1dp. Sin cortes ni adornos
 * (los parámetros cut/accent se aceptan por compatibilidad y se ignoran).
 */
class CutPlate(
    private val density: Float,
    private val fill: Int,
    private val edge: Int,
    private val accent: Int? = null,
    private val cut: Float = 14f,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val half = density / 2f
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawRect(half, half, w - half, h - half, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = edge
        canvas.drawRect(half, half, w - half, h - half, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Fondo plano: el negro del tema, sin cuadrícula. */
class GridBackdrop(private val density: Float) : Drawable() {
    override fun draw(canvas: Canvas) {
        canvas.drawColor(Pulso.VOID)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
