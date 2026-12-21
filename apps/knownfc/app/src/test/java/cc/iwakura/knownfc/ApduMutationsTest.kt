package cc.iwakura.knownfc

import cc.iwakura.total3.posil.Apdu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApduMutationsTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    @Test
    fun sweepsSelectVisaFields() {
        val base = hexToBytes("00A4040007A000000003101000")
        val out = ApduMutations.generate(base, randomCount = 0)
        assertTrue(out.isNotEmpty())
        assertTrue(out.none { it.contentEquals(base) })
        assertTrue(out.all { Apdu.refusal(it) == null })
        assertTrue(out.any { hex(it) == "80A4040007A000000003101000" }) // CLA
        assertTrue(out.any { hex(it) == "00A4020007A000000003101000" }) // P1
        assertTrue(out.any { hex(it) == "00A4040007A00000000310107F" }) // Le
        assertEquals(out.size, out.map(::hex).toSet().size)
    }

    @Test
    fun neverSuggestsRefusedCommands() {
        val base = hexToBytes("80CA9F3600")
        val out = ApduMutations.generate(base, randomCount = 24, seed = 7)
        assertTrue(out.isNotEmpty())
        assertTrue(out.all { Apdu.refusal(it) == null })
        val refused = setOf(0x20, 0x24, 0x2C, 0x88, 0xAE)
        assertTrue(out.none { (it[1].toInt() and 0xff) in refused })
        assertTrue(out.size <= ApduMutations.MAX)
    }

    @Test
    fun randomPartIsDeterministicForSeed() {
        val base = hexToBytes("00B2010C00")
        val a = ApduMutations.generate(base, randomCount = 10, seed = 42)
        val b = ApduMutations.generate(base, randomCount = 10, seed = 42)
        assertEquals(a.map(::hex), b.map(::hex))
    }

    @Test
    fun shortBaseStillSweeps() {
        val out = ApduMutations.generate(hexToBytes("00A40400"), randomCount = 4, seed = 1)
        assertTrue(out.isNotEmpty())
        assertTrue(out.all { it.size >= 4 && Apdu.refusal(it) == null })
        assertTrue(out.any { hex(it) == "00A4040000" || it.size == 5 })
    }

    @Test
    fun tooShortBaseYieldsNothing() {
        assertTrue(ApduMutations.generate(hexToBytes("00A4")).isEmpty())
    }

    @Test
    fun presetsAreValidHexWithHeader() {
        for ((name, body) in ApduPresets.COMMON) {
            val bytes = hexToBytes(body)
            assertTrue("$name length", bytes.size >= 4)
            assertTrue("$name allowed", Apdu.refusal(bytes) == null)
        }
    }

    private fun hexToBytes(h: String) = ByteArray(h.length / 2) { i -> h.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
