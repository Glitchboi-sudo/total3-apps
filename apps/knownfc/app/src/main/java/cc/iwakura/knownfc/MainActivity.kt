package cc.iwakura.knownfc

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/**
 * Shows whether the device's reader is reachable and opens knowNFC backups. Reading a card
 * needs the system image to admit this app (docs/DEVICE.md); until then the app says so.
 */
class MainActivity : Activity() {
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = VOID
        window.navigationBarColor = VOID
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(24))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(VOID)
            addView(content)
        })
        showHome()
        intent?.getStringExtra(EXTRA_OPEN)?.let { showBackup(File(it)) }
    }

    private fun backupsDir(): File = File(getExternalFilesDir(null), "backups").apply { mkdirs() }

    private fun showHome() {
        content.removeAllViews()
        content.addView(text(getString(R.string.app_name), 26f, NEON, bold = true))
        content.addView(text("Clip Total 3", 13f, MUTED))

        val access = Reader.relayAccess()
        val nfc = Reader.standardNfc(this)
        Log.i(TAG, "relay allowed=${access.allowed} detail=${access.detail}; standard nfc $nfc")
        content.addView(panel("Lector del aparato", listOf(
            "" to if (access.allowed) "Disponible. La lectura de tarjetas llega en la siguiente versión."
            else "Sin acceso al lector. La imagen del sistema todavía no admite esta app; por ahora solo se pueden abrir respaldos.",
        ), if (access.allowed) CYAN else AMBER))

        content.addView(text("Respaldos", 16f, TEXT, bold = true).apply { setPadding(0, dp(20), 0, dp(4)) })
        val files = backupsDir().listFiles { f -> f.isFile && f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            content.addView(text("No hay respaldos en el aparato.", 14f, MUTED))
        }
        for (file in files) {
            content.addView(Button(this).apply {
                text = file.name
                isAllCaps = false
                setTextColor(TEXT)
                background = box(RAISED, LINE)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener { showBackup(file) }
            }, spaced())
        }
        content.addView(Button(this).apply {
            text = "Abrir archivo…"
            isAllCaps = false
            setTextColor(VOID)
            background = box(NEON, NEON)
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, PICK_FILE)
            }
        }, spaced())
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != PICK_FILE || resultCode != RESULT_OK || uri == null) return
        // The core reads a path, so the picked document is copied into the app's cache first.
        val copy = File(cacheDir, "picked.json")
        try {
            contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "no se pudo abrir el archivo" }
                copy.outputStream().use { input.copyTo(it) }
            }
            showBackup(copy)
        } catch (e: Exception) {
            showError("No se pudo abrir el archivo: ${e.message}")
        }
    }

    private fun showBackup(file: File) {
        val json = try {
            JSONObject(Core.describeBackup(file.absolutePath))
        } catch (e: Throwable) {
            Log.e(TAG, "core failed", e)
            showError("El núcleo no pudo leer el respaldo: ${e.message}")
            return
        }
        if (json.has("error")) {
            showError(json.getString("error"))
            return
        }
        content.removeAllViews()
        content.addView(backLink())
        content.addView(text(json.getString("title"), 22f, NEON, bold = true))
        if (!json.getBoolean("complete")) {
            content.addView(text("Lectura parcial", 13f, AMBER))
        }
        val sections = json.getJSONArray("sections")
        for (i in 0 until sections.length()) {
            val section = sections.getJSONObject(i)
            val rows = section.getJSONArray("rows")
            content.addView(panel(section.getString("title"), (0 until rows.length()).map {
                rows.getJSONArray(it).getString(0) to rows.getJSONArray(it).getString(1)
            }, LINE))
        }
        Log.i(TAG, "shown backup: title=${json.getString("title")} sections=${sections.length()}")
    }

    private fun showError(message: String) {
        content.removeAllViews()
        content.addView(backLink())
        content.addView(panel("No se pudo abrir", listOf("" to message), DANGER))
        Log.w(TAG, "error shown: $message")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (content.getChildAt(0)?.tag == BACK) showHome() else super.onBackPressed()
    }

    private fun backLink() = text("‹ Respaldos", 15f, CYAN).apply {
        tag = BACK
        setPadding(0, 0, 0, dp(12))
        setOnClickListener { showHome() }
    }

    /** A titled card of rows. A row with an empty label is preformatted text. */
    private fun panel(title: String, rows: List<Pair<String, String>>, edge: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(PANEL, edge)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(text(title.uppercase(), 12f, MUTED, bold = true))
            for ((label, value) in rows) {
                if (label.isEmpty()) {
                    addView(text(value, 13f, TEXT, mono = value.contains('\n')).apply { setPadding(0, dp(6), 0, 0) })
                } else {
                    addView(text(label, 12f, MUTED).apply { setPadding(0, dp(8), 0, 0) })
                    addView(text(value, 15f, TEXT).apply { setTextIsSelectable(true) })
                }
            }
            layoutParams = spaced()
        }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = Typeface.create(if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
            if (mono) setHorizontallyScrolling(false)
        }

    private fun box(fill: Int, edge: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), edge)
        cornerRadius = dp(10).toFloat()
    }

    private fun spaced() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(10) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "knownfc"
        const val PICK_FILE = 1
        const val BACK = "back"
        /** Debug aid: `am start -n cc.iwakura.knownfc/.MainActivity --es open <path>`. */
        const val EXTRA_OPEN = "open"

        // The desktop app's "Pulso" palette (knowNFC src/pulso.css).
        val VOID = Color.parseColor("#0a0c18")
        val PANEL = Color.parseColor("#11142a")
        val RAISED = Color.parseColor("#181c38")
        val LINE = Color.parseColor("#2a2f52")
        val TEXT = Color.parseColor("#eef1fb")
        val MUTED = Color.parseColor("#7d84ad")
        val NEON = Color.parseColor("#ff2f92")
        val CYAN = Color.parseColor("#4fe3dc")
        val AMBER = Color.parseColor("#e8a33d")
        val DANGER = Color.parseColor("#ff4b4b")
    }
}
