package cc.iwakura.wired

import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import java.security.SecureRandom
import java.util.Random

/** What the hotspot is called and how a phone joins it. Pure logic: runs in host tests. */
object Hotspot {
    const val NAME_PREFIX = "Total3-"
    const val PASSPHRASE_LENGTH = 12

    /** Letters and digits that cannot be mistaken for one another when read off a screen. */
    const val PASSPHRASE_ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    /** Quiet zone, in modules, that a QR code needs around it to be read. */
    const val QUIET_ZONE = 4

    /** Four random hex digits. Not derived from a hardware address, which would identify the unit. */
    fun newSuffix(random: Random = SecureRandom()): String = "%04X".format(random.nextInt(0x10000))

    fun networkName(suffix: String): String = NAME_PREFIX + suffix

    fun isOurName(name: String?): Boolean =
        name != null && Regex("${Regex.escape(NAME_PREFIX)}[0-9A-F]{4}").matches(name)

    fun newPassphrase(random: Random = SecureRandom()): String =
        String(CharArray(PASSPHRASE_LENGTH) { PASSPHRASE_ALPHABET[random.nextInt(PASSPHRASE_ALPHABET.length)] })

    /** WPA2 accepts 8 to 63 printable ASCII characters. */
    fun isValidPassphrase(passphrase: String): Boolean =
        passphrase.length in 8..63 && passphrase.all { it in ' '..'~' }

    /** The text phones understand as "join this network" when they scan it. */
    fun joinText(name: String, passphrase: String): String =
        "WIFI:T:WPA;S:${escape(name)};P:${escape(passphrase)};;"

    private fun escape(text: String): String =
        buildString { for (c in text) { if (c in "\\;,:\"") append('\\'); append(c) } }

    /**
     * The QR code for [text] as rows of modules (true = dark), quiet zone included.
     * Medium error correction, the same choice as the PocketTerm hotspot.
     */
    fun qrModules(text: String): Array<BooleanArray> {
        val matrix = Encoder.encode(text, ErrorCorrectionLevel.M, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
        val side = matrix.width + 2 * QUIET_ZONE
        return Array(side) { y ->
            BooleanArray(side) { x ->
                val mx = x - QUIET_ZONE
                val my = y - QUIET_ZONE
                mx in 0 until matrix.width && my in 0 until matrix.height && matrix.get(mx, my).toInt() == 1
            }
        }
    }
}
