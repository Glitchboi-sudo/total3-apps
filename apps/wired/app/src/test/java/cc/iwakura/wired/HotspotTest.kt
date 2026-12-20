package cc.iwakura.wired

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class HotspotTest {
    @Test fun nameHasPrefixAndFourHexDigits() {
        repeat(200) { assertTrue(Hotspot.isOurName(Hotspot.networkName(Hotspot.newSuffix(Random(it.toLong()))))) }
        assertEquals("Total3-00AF", Hotspot.networkName("00AF"))
    }

    @Test fun foreignNamesAreNotOurs() {
        for (name in listOf(null, "", "AndroidAP_1234", "Total3-", "Total3-12", "Total3-zzzz", "Total3-12345", "xTotal3-1234"))
            assertFalse("$name", Hotspot.isOurName(name))
    }

    @Test fun passphraseIsTwelveUnambiguousCharacters() {
        repeat(500) {
            val passphrase = Hotspot.newPassphrase(Random(it.toLong()))
            assertEquals(12, passphrase.length)
            assertTrue(passphrase.none { c -> c in "0O1lIo" })
            assertTrue(Hotspot.isValidPassphrase(passphrase))
        }
    }

    @Test fun passphrasesDiffer() {
        assertNotEquals(Hotspot.newPassphrase(), Hotspot.newPassphrase())
    }

    @Test fun passphraseValidation() {
        assertFalse(Hotspot.isValidPassphrase("short12"))
        assertFalse(Hotspot.isValidPassphrase("x".repeat(64)))
        assertFalse(Hotspot.isValidPassphrase("contraseña123"))
        assertTrue(Hotspot.isValidPassphrase("x".repeat(63)))
    }

    @Test fun joinTextEscapesSpecialCharacters() {
        assertEquals("WIFI:T:WPA;S:Total3-1A2B;P:abcDEF234567;;", Hotspot.joinText("Total3-1A2B", "abcDEF234567"))
        assertEquals("WIFI:T:WPA;S:a\\;b\\:c;P:p\\\\q\\,r\\\"s;;", Hotspot.joinText("a;b:c", "p\\q,r\"s"))
    }

    @Test fun qrHasQuietZoneAndDecodesBack() {
        val text = Hotspot.joinText("Total3-1A2B", "abcDEF234567")
        val modules = Hotspot.qrModules(text)
        assertTrue(modules.all { it.size == modules.size })
        for (i in 0 until Hotspot.QUIET_ZONE) {
            assertTrue(modules[i].none { it })
            assertTrue(modules.none { row -> row[i] || row[row.size - 1 - i] })
        }
        assertEquals(text, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(Scaled(modules, 6)))).text)
    }

    /** The modules as a greyscale picture, [scale] pixels per module. */
    private class Scaled(val modules: Array<BooleanArray>, val scale: Int) :
        LuminanceSource(modules.size * scale, modules.size * scale) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = row?.takeIf { it.size >= width } ?: ByteArray(width)
            for (x in 0 until width) out[x] = if (modules[y / scale][x / scale]) 0 else 0xFF.toByte()
            return out
        }
        override fun getMatrix(): ByteArray {
            val out = ByteArray(width * height)
            for (y in 0 until height) getRow(y, null).copyInto(out, y * width)
            return out
        }
    }
}
