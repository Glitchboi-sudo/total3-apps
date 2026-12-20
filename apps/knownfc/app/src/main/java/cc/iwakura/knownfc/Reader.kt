package cc.iwakura.knownfc

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.nfc.NfcAdapter
import cc.iwakura.total3.posil.Apdu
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
    class Scan(val json: String?, val problem: String?, val viaChip: Boolean = false)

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
        chipOnly: Boolean = false,
    ): Scan {
        return try {
            withClient { client ->
                fun readChip(): String? = Icc.readIfPresent(client) { atr, channel ->
                    onStage(Stage.FOUND)
                    onStage(Stage.READING)
                    Core.readContact(atr, { command -> onCommand(command); channel.exchange(command) }, backups.absolutePath)
                }
                if (chipOnly) {
                    // Chip + NIP: only the contact slot. Wait for a chip instead of going contactless.
                    val deadline = System.nanoTime() + waitMs * 1_000_000
                    onStage(Stage.WAITING)
                    while (true) {
                        val chip = readChip()
                        if (chip != null) return@withClient Scan(chip, null, viaChip = true)
                        if (cancelled() || System.nanoTime() >= deadline) {
                            return@withClient Scan(null, if (cancelled()) "Escaneo cancelado." else
                                "No se detectó ninguna tarjeta en la ranura del chip. Insértala a fondo y reintenta.")
                        }
                        try {
                            Thread.sleep(400)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@withClient Scan(null, "Escaneo cancelado.")
                        }
                    }
                }
                val chip = readChip()
                if (chip != null) {
                    Scan(chip, null, viaChip = true)
                } else {
                    onStage(Stage.WAITING)
                    Scan(Picc.read(client, waitMs = waitMs, cancelled = cancelled) { target, channel ->
                        onStage(Stage.FOUND)
                        onStage(Stage.READING)
                        Core.readContactless(
                            target.type, target.uid, target.atqa, target.sak ?: -1, target.ats,
                            { command -> onCommand(command); channel.exchange(command) }, backups.absolutePath,
                        )
                    }, null, viaChip = false)
                }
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

    /** Outcome of sending the NIP to the chip. [sw] is the card's status word, in hex. */
    class ChipPin(val ok: Boolean, val message: String, val aid: String?, val sw: String?)

    /**
     * Chip + NIP: inserts no card itself. With the card in the contact slot this re-selects the
     * card's payment application (public AID list, the same the core tries when a chip has no
     * PSE) and sends an offline plaintext PIN VERIFY (`00 20 00 80 08 <block>`). Blocking: call
     * it off the main thread. [pinBlock] belongs to the caller, who must zero it afterwards; the
     * PIN is never logged, stored or returned.
     */
    fun verifyChipPin(pinBlock: ByteArray): ChipPin = try {
        withClient { client ->
            Icc.readIfPresent(client, allowPinVerify = true) { _, channel ->
                val aid = PAYMENT_AIDS.firstOrNull { candidate ->
                    val answer = channel.exchange(selectApplication(candidate))
                    answer != null && answer.size >= 2 &&
                        (answer[answer.size - 2].toInt() and 0xff) == 0x90 &&
                        (answer[answer.size - 1].toInt() and 0xff) == 0x00
                }
                if (aid == null) {
                    ChipPin(false, "La tarjeta no ofreció ninguna aplicación de pago conocida.", null, null)
                } else {
                    val command = Apdu.verifyPlain(pinBlock)
                    val answer = try {
                        channel.exchange(command)
                    } finally {
                        command.fill(0)
                    }
                    val aidHex = aid.joinToString("") { "%02X".format(it) }
                    if (answer == null || answer.size < 2) {
                        ChipPin(false, "La tarjeta no respondió a la verificación del NIP.", aidHex, null)
                    } else {
                        val sw1 = answer[answer.size - 2].toInt() and 0xff
                        val sw2 = answer[answer.size - 1].toInt() and 0xff
                        val sw = "%02X%02X".format(sw1, sw2)
                        when {
                            sw1 == 0x90 && sw2 == 0x00 -> ChipPin(true, "NIP correcto.", aidHex, sw)
                            sw1 == 0x63 && (sw2 and 0xF0) == 0xC0 -> {
                                val tries = sw2 and 0x0F
                                val message = if (tries == 0) "NIP bloqueado: la tarjeta ya no tiene intentos."
                                else "NIP incorrecto · quedan $tries intento(s)."
                                ChipPin(false, message, aidHex, sw)
                            }
                            else -> ChipPin(false, "La tarjeta respondió $sw a la verificación del NIP.", aidHex, sw)
                        }
                    }
                }
            }
        } ?: ChipPin(false, "No hay tarjeta en la ranura del chip. Insértala y reintenta.", null, null)
    } catch (e: ReaderException) {
        ChipPin(false, "El lector de chip falló (${e.message}). Retira la tarjeta y reintenta.", null, null)
    } catch (e: PosilException) {
        ChipPin(false, when (e.reason) {
            PosilException.Reason.REJECTED -> "El lector está en uso por otra app, o esta app no está admitida. Cierra la otra app y reintenta."
            PosilException.Reason.NOT_READY -> "El procesador de la terminal no está listo. Espera unos segundos y reintenta."
            PosilException.Reason.TIMEOUT -> "El lector no respondió a tiempo. Reintenta; si se repite, reinicia la terminal."
            PosilException.Reason.DISCONNECTED -> "Se cortó la conexión con el lector. Reintenta."
            PosilException.Reason.REFUSED -> "La app se negó a enviar el comando: ${e.message}."
        }, null, null)
    } catch (e: IOException) {
        ChipPin(false, "Se cortó la conexión con el lector: ${e.message}.", null, null)
    }

    private fun selectApplication(aid: ByteArray): ByteArray =
        byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, aid.size.toByte()) + aid + byteArrayOf(0x00)

    /** Public payment AIDs, in the same order as the core's reading.rs. */
    private val PAYMENT_AIDS: List<ByteArray> = listOf(
        "A0000000031010", "A0000000032010", "A0000000041010", "A0000000043060",
        "A00000002501", "A0000007241010", "A0000001523010", "A0000000651010", "A000000333010101",
    ).map { text -> ByteArray(text.length / 2) { i -> text.substring(i * 2, i * 2 + 2).toInt(16).toByte() } }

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
