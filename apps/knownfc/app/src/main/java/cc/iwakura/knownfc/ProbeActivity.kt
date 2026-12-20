package cc.iwakura.knownfc

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView

/**
 * First build: reports what an ordinary app can reach on this device. It sends nothing to any
 * reader. Each line is also written to logcat under the tag "knownfc".
 */
class ProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            setPadding(32, 96, 32, 32)
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply { addView(text) })

        val lines = mutableListOf<String>()
        lines += "knowNFC probe ${packageManager.getPackageInfo(packageName, 0).versionName}"
        lines += "device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        lines += "feature android.hardware.nfc: ${packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)}"
        lines += "NfcAdapter.getDefaultAdapter: ${describeAdapter()}"
        lines += "posrelay socket: ${probeRelaySocket()}"
        text.text = lines.joinToString("\n\n")
        lines.forEach { Log.i(TAG, it) }
    }

    private fun describeAdapter(): String = try {
        val adapter = NfcAdapter.getDefaultAdapter(this)
        if (adapter == null) "null (no NFC service)" else "present, enabled=${adapter.isEnabled}"
    } catch (e: Exception) {
        "failed: $e"
    }

    /** Connects to the relay socket and closes it at once; no request is written. */
    private fun probeRelaySocket(): String {
        val socket = LocalSocket()
        return try {
            socket.connect(LocalSocketAddress(RELAY_SOCKET, LocalSocketAddress.Namespace.RESERVED))
            "connected (this app is allowed)"
        } catch (e: Exception) {
            "refused: ${e.message}"
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private companion object {
        const val TAG = "knownfc"
        const val RELAY_SOCKET = "posrelay"
    }
}
