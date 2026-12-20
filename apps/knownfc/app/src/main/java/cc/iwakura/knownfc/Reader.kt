package cc.iwakura.knownfc

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.nfc.NfcAdapter
import cc.iwakura.total3.posil.PosilClient
import cc.iwakura.total3.posil.PosilException
import cc.iwakura.total3.posil.Printer
import java.io.IOException

/** The device's peripherals as this app reaches them: through the relay socket `posrelay`. */
object Reader {
    private const val RELAY_SOCKET = "posrelay"

    data class Access(val allowed: Boolean, val detail: String)

    private fun connect() = LocalSocket().apply {
        connect(LocalSocketAddress(RELAY_SOCKET, LocalSocketAddress.Namespace.RESERVED))
    }

    /** Opens the relay socket and closes it at once; no request is written. */
    fun relayAccess(): Access = try {
        connect().close()
        Access(true, "connected")
    } catch (e: Exception) {
        Access(false, e.message ?: e.toString())
    }

    fun standardNfc(context: Context): String {
        val feature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
        val adapter = try { NfcAdapter.getDefaultAdapter(context) != null } catch (_: Exception) { false }
        return "feature=$feature adapter=$adapter"
    }

    /**
     * Prints a raster on the thermal printer. Blocking: call it off the main thread. Returns
     * `null` on success, or a sentence for the user saying why nothing (or not everything) printed.
     */
    fun print(raster: ByteArray): String? {
        val socket = try {
            connect()
        } catch (e: IOException) {
            return "Sin acceso a la impresora. La imagen del sistema todavía no admite esta app (${e.message})."
        }
        return try {
            PosilClient(socket.inputStream, socket.outputStream).use { client ->
                client.start()
                Printer.print(client, raster)
            }
            null
        } catch (e: Printer.PrintException) {
            when (e.problem) {
                Printer.Problem.NO_PAPER -> "No hay papel. Coloca un rollo y vuelve a imprimir."
                Printer.Problem.TOO_HOT -> "La impresora está muy caliente. Espera unos minutos y vuelve a intentar."
                Printer.Problem.NO_PRINTER, Printer.Problem.REFUSED -> "El aparato no reporta una impresora."
                Printer.Problem.STATUS_UNKNOWN -> "La impresora no informó su estado; no se imprimió."
                Printer.Problem.FAILED -> "La impresión falló: ${e.message}."
            }
        } catch (e: PosilException) {
            when (e.reason) {
                PosilException.Reason.REJECTED -> "El lector está en uso por otra app, o esta app no está admitida. Cierra la otra app y reintenta."
                PosilException.Reason.NOT_READY -> "El procesador de la terminal no está listo. Espera unos segundos y reintenta."
                PosilException.Reason.TIMEOUT -> "La impresora no respondió a tiempo."
                PosilException.Reason.DISCONNECTED -> "Se cortó la conexión con la impresora; el ticket puede haber salido incompleto."
                PosilException.Reason.REFUSED -> "La app se negó a enviar un comando: ${e.message}."
            }
        } catch (e: IOException) {
            "Se cortó la conexión con la impresora: ${e.message}."
        } finally {
            try { socket.close() } catch (_: IOException) {}
        }
    }
}
