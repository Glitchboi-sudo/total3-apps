package cc.iwakura.knownfc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemesTest {
    @Test
    fun defaultIsVaporwaveWithOriginalPalette() {
        assertEquals(Themes.VAPORWAVE, Themes.DEFAULT)
        assertEquals("vaporwave", Themes.DEFAULT.id)
        assertEquals(0xFF0A0C18.toInt(), Themes.VAPORWAVE.void)
        assertEquals(0xFFFF2F92.toInt(), Themes.VAPORWAVE.neon)
        assertEquals(0xFF4FE3DC.toInt(), Themes.VAPORWAVE.cyan)
    }

    @Test
    fun carbonHasTheBlackOrangePalette() {
        assertEquals("carbon", Themes.CARBON.id)
        assertEquals(0xFF0F0F0F.toInt(), Themes.CARBON.void)
        assertEquals(0xFFEF934D.toInt(), Themes.CARBON.neon)
    }

    @Test
    fun idsAndNamesAreUniqueAndIdsArePrefSafe() {
        assertEquals(Themes.ALL.size, Themes.ALL.map { it.id }.toSet().size)
        assertEquals(Themes.ALL.size, Themes.ALL.map { it.name }.toSet().size)
        assertTrue(Themes.ALL.all { it.id.matches(Regex("[a-z0-9-]+")) })
        assertTrue(Themes.ALL.size in 7..12)
    }

    @Test
    fun byIdFallsBackToDefault() {
        assertEquals(Themes.CARBON, Themes.byId("carbon"))
        assertEquals(Themes.GRUVBOX, Themes.byId("gruvbox"))
        assertEquals(Themes.DEFAULT, Themes.byId("does-not-exist"))
        assertEquals(Themes.DEFAULT, Themes.byId(null))
    }

    @Test
    fun everyPaletteIsOpaqueAndReadable() {
        for (t in Themes.ALL) {
            val colors = listOf(t.void, t.panel, t.raised, t.line, t.lineDim, t.text, t.muted, t.faint, t.neon, t.neonDim, t.cyan, t.amber, t.danger)
            assertTrue("${t.id} opaque", colors.all { (it ushr 24) == 0xFF })
            assertNotEquals("${t.id} accent differs from text", t.neon, t.text)
            assertNotEquals("${t.id} accent differs from void", t.neon, t.void)
        }
    }
}
