package cc.iwakura.knownfc

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.nfc.NfcAdapter
import cc.iwakura.total3.posil.Icc
import cc.iwakura.total3.posil.Msr
import cc.iwakura.total3.posil.Picc
import cc.iwakura.total3.posil.PosilClient
import cc.iwakura.total3.posil.PosilException
import cc.iwakura.total3.posil.Printer
import cc.iwakura.total3.posil.ReaderException
import java.io.File
import java.io.IOException

/** The device's peripherals as this app reaches them: through the relay socket `posrelay`. */
object Reader {
    private const val RELAY_SOCKET = "posrelay"

    data class Access(val allowed: Boolean, val detail: String)

    private fun connect() = LocalSocket().apply {
        connect(LocalSocketAddress(RELAY_SOCKET, LocalSocketAddress.Namespace.RESERVED))
    }

    /**
     * Closes a relay socket so the relay sees it at once. A plain close does not interrupt the
     * client's reader thread, blocked in a read, and the descriptor then stays open: the relay
     * kept the session and answered "busy" to this app's next connection (measured).
     */
    private fun hangUp(socket: LocalSocket) {
        try { socket.shutdownInput() } catch (_: IOException) {}
        try { socket.shutdownOutput() } catch (_: IOException) {}
        try { socket.close() } catch (_: IOException) {}
    }

    /**
     * Connects, waits until the secure processor is ready, runs [block] and hangs up. The daemon
     * behind the relay resets a connection made while it is still tearing down the previous one
     * (measured: a connect within 100 ms of a close fails with "connection reset"), so a
     * rejection is retried a few times.
     */
    private fun <T> withClient(block: (PosilClient) -> T): T {
        var attempt = 0
        while (true) {
            val socket = try {
                connect()
            } catch (e: IOException) {
                throw PosilException(PosilException.Reason.REJECTED, "no access to the relay socket: ${e.message}")
            }
            val client = PosilClient(socket.inputStream, socket.outputStream)
            try {
                try {
                    // After any session the daemon refuses connections for some seconds and the
                    // relay keeps retrying on its own (measured: up to about 6 s), so wait for it.
                    client.start(greetingTimeoutMs = 20_000)
                } catch (e: PosilException) {
                    if (e.reason != PosilException.Reason.REJECTED || ++attempt >= 4) throw e
                    Thread.sleep(400L * attempt)
                    continue
                }
                return block(client)
            } finally {
                hangUp(socket)
                client.close()
            }
        }
    }

    @Volatile private var access: Access? = null

    /**
     * Whether the relay socket lets this app in, checked once per process by opening the socket
     * and closing it at once. Not repeated: every connection, even an empty one, makes the
     * daemon refuse the next one for some seconds, which made a scan started right after it fail.
     */
    fun relayAccess(): Access = access ?: try {
        hangUp(connect())
        Access(true, "connected")
    } catch (e: Exception) {
        Access(false, e.message ?: e.toString())
    }.also { access = it }

    fun standardNfc(context: Context): String {
        val feature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
        val adapter = try { NfcAdapter.getDefaultAdapter(context) != null } catch (_: Exception) { false }
        return "feature=$feature adapter=$adapter"
    }

    /** How far a scan has got, for whoever draws it. */
    enum class Stage { WAITING, FOUND, READING }

    /** The card as the core's JSON, or a sentence for the user saying why there is none. */
    class Scan(val json: String?, val problem: String?)

    /**
     * Reads one card: the chip in the contact slot if there is one, otherwise the contactless
     * card presented within [waitMs]. The capture is saved in [backups] by the core. Blocking:
     * call it off the main thread. [onCommand] receives each command APDU sent (never answers,
     * which may hold cardholder data). [cancelled] ends the wait for a card, not a read under way.
     */
    fun scan(
        backups: File,
        waitMs: Long = 30_000,
        cancelled: () -> Boolean,
        onStage: (Stage) -> Unit,
        onCommand: (ByteArray) -> Unit,
    ): Scan {
        return try {
            withClient { client ->
                val chip = Icc.readIfPresent(client) { atr, channel ->
                    onStage(Stage.FOUND)
                    onStage(Stage.READING)
                    Core.readContact(atr, { command -> onCommand(command); channel.exchange(command) }, backups.absolutePath)
                }
                onStage(Stage.WAITING)
                Scan(chip ?: Picc.read(client, waitMs = waitMs, cancelled = cancelled) { target, channel ->
                    onStage(Stage.FOUND)
                    onStage(Stage.READING)
                    Core.readContactless(
                        target.type, target.uid, target.atqa, target.sak ?: -1, target.ats,
                        { command -> onCommand(command); channel.exchange(command) }, backups.absolutePath,
                    )
                }, null)
            }
        } catch (e: ReaderException) {
            Scan(null, when (e.problem) {
                ReaderException.Problem.NO_CARD -> "No se detectó ninguna tarjeta. Acércala a la antena, o inserta el chip, y vuelve a escanear."
                ReaderException.Problem.SEVERAL_CARDS -> "Hay varias tarjetas sobre el lector. Deja solo una y vuelve a escanear."
                ReaderException.Problem.OPEN_FAILED -> "El lector no se pudo encender (${e.message}). Retira la tarjeta, espera unos segundos y reintenta."
                ReaderException.Problem.UNREADABLE -> "El lector detectó una tarjeta que no supo describir (${e.message}). Prueba con una sola tarjeta sobre la antena."
                ReaderException.Problem.CANCELLED -> "Escaneo cancelado."
            })
        } catch (e: PosilException) {
            Scan(null, when (e.reason) {
                PosilException.Reason.REJECTED -> "El lector está en uso por otra app, o esta app no está admitida. Cierra la otra app y reintenta."
                PosilException.Reason.NOT_READY -> "El procesador de la terminal no está listo. Espera unos segundos y reintenta."
                PosilException.Reason.TIMEOUT -> "El lector no respondió a tiempo. Reintenta; si se repite, reinicia la terminal."
                PosilException.Reason.DISCONNECTED -> "Se cortó la conexión con el lector. Vuelve a escanear."
                PosilException.Reason.REFUSED -> "La app se negó a enviar un comando: ${e.message}."
            })
        } catch (e: IOException) {
            Scan(null, "Se cortó la conexión con el lector: ${e.message}.")
        }
    }

    /** A swipe's summary, or a sentence for the user saying why there is none. */
    class Swipe(val summary: Msr.Summary?, val problem: String?)

    /**
     * Waits up to [waitMs] for a card to be swiped through the magnetic stripe reader. Blocking:
     * call it off the main thread. Only the summary leaves the reader module; the track itself
     * is never logged, stored or returned.
     */
    fun swipe(waitMs: Long = 30_000, cancelled: () -> Boolean): Swipe = try {
        Swipe(withClient { client -> Msr.read(client, waitMs = waitMs, cancelled = cancelled) }, null)
    } catch (e: ReaderException) {
        Swipe(null, when (e.problem) {
            ReaderException.Problem.NO_CARD -> "No se detectó ningún deslizamiento. Pasa la tarjeta por la ranura de un solo movimiento y vuelve a intentar."
            ReaderException.Problem.OPEN_FAILED -> "El lector de banda no se pudo abrir (${e.message}). Espera unos segundos y reintenta."
            ReaderException.Problem.CANCELLED -> "Lectura cancelada."
            else -> "El lector de banda falló: ${e.message}."
        })
    } catch (e: PosilException) {
        Swipe(null, when (e.reason) {
            PosilException.Reason.REJECTED -> "El lector está en uso por otra app, o esta app no está admitida. Cierra la otra app y reintenta."
            PosilException.Reason.NOT_READY -> "El procesador de la terminal no está listo. Espera unos segundos y reintenta."
            PosilException.Reason.TIMEOUT -> "El lector no respondió a tiempo. Reintenta; si se repite, reinicia la terminal."
            PosilException.Reason.DISCONNECTED -> "Se cortó la conexión con el lector. Vuelve a intentar."
            PosilException.Reason.REFUSED -> "La app se negó a enviar un comando: ${e.message}."
        })
    } catch (e: IOException) {
        Swipe(null, "Se cortó la conexión con el lector: ${e.message}.")
    }

    /**
     * Prints a raster on the thermal printer. Blocking: call it off the main thread. Returns
     * `null` on success, or a sentence for the user saying why nothing (or not everything) printed.
     */
    fun print(raster: ByteArray): String? {
        return try {
            withClient { client ->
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
        }
    }
}
