package cc.iwakura.total3.posil

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread

/**
 * An in-process stand-in for posrelay + xc-posild with the reply shapes the developer guide
 * documents: 4096 and 4097 on connect, void replies with 20 trailing bytes, GeneralRsp replies,
 * one 4146 event per print chunk. Written for these tests; it is not the firmware project's fake.
 */
class FakeDaemon(
    private val greet: Boolean = true,
    private val spState: Int = Posil.SP_READY,
    /** Data of the PRINTER_CHECK reply. */
    private val printerStatus: ByteArray = status(paper = 1, temperature = 31),
    /** Status word of the 4146 event for chunk index N; default 0. */
    private val printCodes: Map<Int, Int> = emptyMap(),
    private val silentCommands: Set<Int> = emptySet(),
    /** Status word and data of each PICC_DETECT in turn; the last one repeats. */
    private val detects: List<Pair<Int, ByteArray?>> = listOf(Picc.CODE_NO_CARD to null),
    private val piccOpenCode: Int = 0,
    /** Whether a card sits in the chip slot, and what it answers to the reset. */
    private val chipPresent: Boolean = false,
    private val atr: ByteArray? = byteArrayOf(0x3B, 0x68, 0x00, 0x00),
    /** The card: answer to a command APDU, or `null` for a status word that carries no data. */
    private val card: (ByteArray) -> ByteArray? = { null },
    /** Status word and data of each MAGCARD_GET_DATA in turn; the last one repeats. */
    private val swipes: List<Pair<Int, ByteArray?>> = listOf(Msr.CODE_NO_SWIPE to null),
    /** Data of a 4129 event sent right after MAGCARD_OPEN, and of one sent after the first GET_DATA. */
    private val swipeEcho: ByteArray? = null,
    private val swipeEvent: ByteArray? = null,
    private val magcardOpenError: Int = 0,
) {
    private var detectCount = 0
    private var swipeCount = 0

    /** Every request received: command id and its argument bytes. */
    val received = mutableListOf<Pair<Int, ByteArray>>()

    private val toClient = PipedOutputStream()
    private val fromClient = PipedInputStream(1 shl 16)
    val clientInput = PipedInputStream(toClient, 1 shl 16)
    val clientOutput = PipedOutputStream(fromClient)

    init {
        thread(name = "fake-daemon", isDaemon = true) { run() }
    }

    fun client() = PosilClient(clientInput, clientOutput)

    private fun run() {
        try {
            if (!greet) {
                toClient.close()
                return
            }
            send(ParcelOut().int(1).int(Posil.EVENT_CONNECTED).ints(4))
            send(ParcelOut().int(1).int(Posil.EVENT_SP_STATE).int(spState))
            val input = DataInputStream(fromClient)
            while (true) {
                val length = input.readInt()
                val payload = ByteArray(length).also { input.readFully(it) }
                val parcel = ParcelIn(payload)
                val cmd = parcel.int()
                val serial = parcel.int()
                val args = payload.copyOfRange(8, payload.size)
                synchronized(received) { received += cmd to args }
                if (cmd in silentCommands) continue
                when (cmd) {
                    Posil.SCREEN_STATE, Posil.SP_POWER -> void(serial)
                    Posil.PRINTER_CHECK -> general(serial, cmd, 0, printerStatus)
                    Posil.PRINTER_SET_PARAM, Posil.PRINTER_CTRL_FEED -> general(serial, cmd, 0, ByteArray(0))
                    Posil.PRINTER_PRINT -> {
                        val index = ParcelIn(args).let { it.int(); it.int() }
                        void(serial)
                        send(generalBody(ParcelOut().int(1).int(Posil.EVENT_PRINT_RESULT), cmd, printCodes[index] ?: 0, ByteArray(0)))
                    }
                    Posil.MAGCARD_OPEN -> {
                        if (magcardOpenError != 0) send(ParcelOut().int(0).int(serial).int(magcardOpenError)) else void(serial)
                        swipeEcho?.let { send(generalBody(ParcelOut().int(1).int(Posil.EVENT_SWIPE), cmd, 0, it)) }
                    }
                    Posil.MAGCARD_GET_DATA -> {
                        val (code, data) = swipes[minOf(swipeCount++, swipes.lastIndex)]
                        general(serial, cmd, code, data)
                        if (swipeCount == 1) swipeEvent?.let { send(generalBody(ParcelOut().int(1).int(Posil.EVENT_SWIPE), cmd, 0, it)) }
                    }
                    Posil.MAGCARD_CLOSE -> general(serial, cmd, 0, null)
                    Posil.PICC_OPEN -> general(serial, cmd, piccOpenCode, null)
                    Posil.PICC_CLOSE, Posil.PICC_REMOVE, Posil.ICC_SELECT_SLOT, Posil.ICC_CLOSE -> general(serial, cmd, 0, null)
                    Posil.PICC_DETECT -> {
                        val (code, data) = detects[minOf(detectCount++, detects.lastIndex)]
                        general(serial, cmd, code, data)
                    }
                    Posil.ICC_DETECT -> general(serial, cmd, if (chipPresent) 0 else 0xF101, null)
                    Posil.ICC_OPEN -> general(serial, cmd, if (atr != null) 0 else 0xF102, atr)
                    Posil.PICC_APDU, Posil.ICC_APDU -> {
                        val answer = card(ParcelIn(args).bytes()!!)
                        general(serial, cmd, if (answer != null) 0 else 0xF320, answer)
                    }
                    else -> send(ParcelOut().int(0).int(serial).int(Posil.ERROR_NOT_SUPPORTED))
                }
            }
        } catch (_: IOException) {
        }
    }

    private fun void(serial: Int) =
        send(ParcelOut().int(0).int(serial).int(0).int(4).int(0).int(0).int(0).int(0))

    private fun general(serial: Int, cmd: Int, code: Int, data: ByteArray?) =
        send(generalBody(ParcelOut().int(0).int(serial).int(0), cmd, code, data))

    private fun generalBody(head: ParcelOut, cmd: Int, code: Int, data: ByteArray?) =
        head.int(2).int(0).int(0).int(cmd).int(code).bytes(data).int(3).int(0)

    private fun send(parcel: ParcelOut) = write(toClient, parcel.toByteArray())

    private fun write(out: OutputStream, payload: ByteArray) {
        val n = payload.size
        synchronized(out) {
            out.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + payload)
            out.flush()
        }
    }

    fun commands(): List<Int> = synchronized(received) { received.map { it.first } }

    companion object {
        /** type 1, 384 wide, continuous, name, temperature, paper. */
        fun status(paper: Int, temperature: Int, type: Int = 1): ByteArray =
            byteArrayOf(type.toByte(), 0x01, 0x80.toByte(), 0xFF.toByte(), 0xFF.toByte()) +
                byteArrayOf(1, 11) + "H_H_PRT48GE".toByteArray() +
                byteArrayOf(2, 1, temperature.toByte(), 3, 1, paper.toByte())
    }
}
