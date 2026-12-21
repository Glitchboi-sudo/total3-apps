package cc.iwakura.wired

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * One screen: the hotspot's state, how to join it (name, passphrase, QR), who is connected and
 * where their traffic goes out. Without the privileges the image must grant, it still shows the
 * live state and sends the user to the system's own hotspot settings.
 */
class MainActivity : Activity() {
    private lateinit var tether: Tether
    private lateinit var content: LinearLayout
    private var busy = false
    private var problem: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tether = Tether(this)
        Log.i(Tether.TAG, "privileged=${tether.privileged}")
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BACKGROUND)
            addView(content)
            // Keep the first and last rows clear of the status and navigation bars.
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                content.setPadding(dp(20), bars.top + dp(16), dp(20), bars.bottom + dp(32))
                insets
            }
        }
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        tether.watch(mainExecutor) { busy = false; draw() }
        draw()
    }

    override fun onStop() {
        tether.unwatch()
        super.onStop()
    }

    private fun draw() {
        val state = tether.state
        val config = tether.config()
        content.removeAllViews()
        line("WIRED", 28f, ACCENT, bold = true)
        line(if (state.on) "PUNTO DE ACCESO ENCENDIDO" else "PUNTO DE ACCESO APAGADO", 15f, if (state.on) ACCENT else DIM)
        problem?.let { line(it, 14f, WARNING) }

        if (config != null) {
            pair("Red", config.name ?: "—")
            pair("Clave", config.passphrase ?: "—")
            pair("Banda", if (config.band and Tether.BAND_5GHZ != 0 && config.band and Tether.BAND_2GHZ == 0) "5 GHz" else "2.4 GHz")
            val name = config.name
            val passphrase = config.passphrase
            if (name != null && passphrase != null) content.addView(qr(Hotspot.joinText(name, passphrase)))
        } else {
            line("Wired está instalada como app normal: Android no le deja encender el punto de acceso ni ver su clave. " +
                "Falta que la imagen del aparato la instale con privilegios.", 14f, WARNING)
        }

        pair("Internet para los equipos", when {
            !state.on -> "—"
            state.upstream == null -> "SIN SALIDA"
            else -> state.upstream
        })
        pair("Equipos conectados", state.clients.size.toString())
        for (client in state.clients) line("  ${client.name ?: "(sin nombre)"}  ${client.address ?: ""}", 14f, TEXT)

        if (tether.privileged) {
            button(if (state.on) "APAGAR" else "ENCENDER", enabled = !busy) { if (state.on) switchOff() else confirmSwitchOn() }
            if (!state.on) {
                button("NUEVA CLAVE", enabled = !busy) { applyConfig(newPassphrase = true) }
                val five = config != null && config.band == Tether.BAND_5GHZ
                button(if (five) "CAMBIAR A 2.4 GHz" else "CAMBIAR A 5 GHz", enabled = !busy) {
                    applyConfig(band = if (five) Tether.BAND_2GHZ else Tether.BAND_5GHZ)
                }
            }
        } else {
            button("ABRIR AJUSTES DEL SISTEMA", enabled = true) {
                startActivity(Intent("android.settings.TETHER_SETTINGS"))
            }
        }
    }

    private fun confirmSwitchOn() {
        val warning = if (tether.wifiClientInUse)
            "El aparato está conectado a una red Wi-Fi y el radio no puede hacer las dos cosas: esa conexión se va a cortar."
        else "Los equipos que se conecten van a usar los datos del SIM."
        val dialog = AlertDialog.Builder(this)
            .setTitle("Encender el punto de acceso")
            .setMessage(warning)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Encender") { _, _ -> switchOn() }
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
    }

    private fun switchOn() {
        // First use: give the hotspot the house name and a fresh passphrase.
        if (!Hotspot.isOurName(tether.config()?.name) && !applyConfig(newPassphrase = true)) return
        busy = true
        problem = null
        draw()
        tether.start(mainExecutor) { failure ->
            busy = false
            problem = failure?.let { "No se pudo encender el punto de acceso ($it)." }
            Log.i(Tether.TAG, "start: ${failure ?: "ok"}")
            draw()
        }
    }

    private fun switchOff() {
        problem = if (tether.stop()) null else "No se pudo apagar el punto de acceso."
        draw()
    }

    /** Stores the hotspot settings, keeping whatever is not being changed. */
    private fun applyConfig(newPassphrase: Boolean = false, band: Int? = null): Boolean {
        val current = tether.config()
        val preferences = getSharedPreferences("wired", Context.MODE_PRIVATE)
        val suffix = preferences.getString("suffix", null)
            ?: Hotspot.newSuffix().also { preferences.edit().putString("suffix", it).apply() }
        val passphrase = current?.passphrase?.takeIf { !newPassphrase && Hotspot.isValidPassphrase(it) } ?: Hotspot.newPassphrase()
        val chosenBand = band ?: current?.band?.takeIf { it == Tether.BAND_5GHZ } ?: Tether.BAND_2GHZ
        val stored = tether.configure(Hotspot.networkName(suffix), passphrase, chosenBand)
        Log.i(Tether.TAG, "configure: stored=$stored passphraseLength=${passphrase.length} band=$chosenBand")
        problem = if (stored) null else "El sistema no aceptó la configuración del punto de acceso."
        draw()
        return stored
    }

    /** Black on white, whole pixels per module and nothing drawn over it, so cameras read it. */
    private fun qr(text: String): View {
        val modules = Hotspot.qrModules(text)
        val scale = maxOf(1, (resources.displayMetrics.widthPixels - dp(80)) / modules.size)
        val side = modules.size * scale
        val pixels = IntArray(side * side) { i -> if (modules[(i / side) / scale][(i % side) / scale]) Color.BLACK else Color.WHITE }
        return ImageView(this).apply {
            setImageBitmap(Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888))
            layoutParams = LinearLayout.LayoutParams(side, side).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(16)
                bottomMargin = dp(16)
            }
        }
    }

    private fun line(text: String, size: Float, color: Int, bold: Boolean = false) {
        content.addView(TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            typeface = if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(6))
        })
    }

    private fun pair(label: String, value: String) {
        line(label.uppercase(), 11f, DIM)
        content.addView(TextView(this).apply {
            text = value
            textSize = 18f
            setTextColor(TEXT)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        })
    }

    private fun button(label: String, enabled: Boolean, action: () -> Unit) {
        content.addView(Button(this).apply {
            text = label
            isAllCaps = false // labels carry units such as GHz
            isEnabled = enabled
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(12) }
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val BACKGROUND = 0xFF0B0E14.toInt()
        const val TEXT = 0xFFE6E6E6.toInt()
        const val DIM = 0xFF8A93A6.toInt()
        const val ACCENT = 0xFF4DE1C1.toInt()
        const val WARNING = 0xFFFFB454.toInt()
    }
}
