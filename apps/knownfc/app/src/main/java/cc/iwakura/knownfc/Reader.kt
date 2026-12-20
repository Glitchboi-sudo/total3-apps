package cc.iwakura.knownfc

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.nfc.NfcAdapter

/** What this app can reach on the device. Sends nothing to any reader. */
object Reader {
    private const val RELAY_SOCKET = "posrelay"

    data class Access(val allowed: Boolean, val detail: String)

    /** Opens the relay socket and closes it at once; no request is written. */
    fun relayAccess(): Access {
        val socket = LocalSocket()
        return try {
            socket.connect(LocalSocketAddress(RELAY_SOCKET, LocalSocketAddress.Namespace.RESERVED))
            Access(true, "connected")
        } catch (e: Exception) {
            Access(false, e.message ?: e.toString())
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    fun standardNfc(context: Context): String {
        val feature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
        val adapter = try { NfcAdapter.getDefaultAdapter(context) != null } catch (_: Exception) { false }
        return "feature=$feature adapter=$adapter"
    }
}
