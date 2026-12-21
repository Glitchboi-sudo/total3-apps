package cc.iwakura.knownfc

/**
 * One Sigint palette. To add a theme: add a value here and put it in [Themes.ALL]; the picker in
 * Options and the whole UI (through [Pulso]) pick it up with no other change.
 */
data class Theme(
    val id: String,
    val name: String,
    val void: Int,
    val panel: Int,
    val raised: Int,
    val line: Int,
    val lineDim: Int,
    val text: Int,
    val muted: Int,
    val faint: Int,
    val neon: Int,
    val neonDim: Int,
    val cyan: Int,
    val amber: Int,
    val danger: Int,
)

/** Built-in palettes. First one is the default when the user has never chosen a theme. */
object Themes {
    /** Original Sigint look (blue background, pink/cyan accents). */
    val VAPORWAVE = Theme(
        "vaporwave", "Vaporwave",
        0xFF0A0C18.toInt(), 0xFF11142A.toInt(), 0xFF181C38.toInt(), 0xFF2A2F52.toInt(), 0xFF1A1D38.toInt(),
        0xFFEEF1FB.toInt(), 0xFF7D84AD.toInt(), 0xFF494F78.toInt(),
        0xFFFF2F92.toInt(), 0xFF7A1F52.toInt(), 0xFF4FE3DC.toInt(), 0xFFE8A33D.toInt(), 0xFFFF4B4B.toInt(),
    )

    /** Black + warm orange, straight corners. */
    val CARBON = Theme(
        "carbon", "Carbon",
        0xFF0F0F0F.toInt(), 0xFF171617.toInt(), 0xFF1F1E20.toInt(), 0xFF312F33.toInt(), 0xFF1D1B1F.toInt(),
        0xFFF4DECD.toInt(), 0xFFA39584.toInt(), 0xFF6B6259.toInt(),
        0xFFEF934D.toInt(), 0xFF7D4F2C.toInt(), 0xFFF4B585.toInt(), 0xFFC98A4A.toInt(), 0xFFD8584A.toInt(),
    )

    val GRUVBOX = Theme(
        "gruvbox", "Gruvbox",
        0xFF282828.toInt(), 0xFF32302F.toInt(), 0xFF3C3836.toInt(), 0xFF504945.toInt(), 0xFF3C3836.toInt(),
        0xFFEBDBB2.toInt(), 0xFFBDAE93.toInt(), 0xFF7C6F64.toInt(),
        0xFFFE8019.toInt(), 0xFFA3591C.toInt(), 0xFF8EC07C.toInt(), 0xFFD79921.toInt(), 0xFFFB4934.toInt(),
    )

    val CAPPUCCINO = Theme(
        "cappuccino", "Cappuccino",
        0xFF1E1613.toInt(), 0xFF2A1E19.toInt(), 0xFF362722.toInt(), 0xFF4A352C.toInt(), 0xFF2E211C.toInt(),
        0xFFF3E7D9.toInt(), 0xFFC2A892.toInt(), 0xFF806A59.toInt(),
        0xFFD9A066.toInt(), 0xFF8A5F3A.toInt(), 0xFFE0B186.toInt(), 0xFFC98F3F.toInt(), 0xFFE06C5A.toInt(),
    )

    val NORD = Theme(
        "nord", "Nord",
        0xFF2E3440.toInt(), 0xFF3B4252.toInt(), 0xFF434C5E.toInt(), 0xFF4C566A.toInt(), 0xFF353C4A.toInt(),
        0xFFECEFF4.toInt(), 0xFFD8DEE9.toInt(), 0xFF7B88A1.toInt(),
        0xFF88C0D0.toInt(), 0xFF4F7A86.toInt(), 0xFF81A1C1.toInt(), 0xFFEBCB8B.toInt(), 0xFFBF616A.toInt(),
    )

    val DRACULA = Theme(
        "dracula", "Dracula",
        0xFF282A36.toInt(), 0xFF343746.toInt(), 0xFF44475A.toInt(), 0xFF6272A4.toInt(), 0xFF3A3D4C.toInt(),
        0xFFF8F8F2.toInt(), 0xFFBDC0D0.toInt(), 0xFF6272A4.toInt(),
        0xFFBD93F9.toInt(), 0xFF6F55A3.toInt(), 0xFF8BE9FD.toInt(), 0xFFFFB86C.toInt(), 0xFFFF5555.toInt(),
    )

    val TOKYO_NIGHT = Theme(
        "tokyo-night", "Tokyo Night",
        0xFF1A1B26.toInt(), 0xFF1F2335.toInt(), 0xFF292E42.toInt(), 0xFF3B4261.toInt(), 0xFF23273A.toInt(),
        0xFFC0CAF5.toInt(), 0xFFA9B1D6.toInt(), 0xFF565F89.toInt(),
        0xFF7AA2F7.toInt(), 0xFF43618F.toInt(), 0xFF7DCFFF.toInt(), 0xFFE0AF68.toInt(), 0xFFF7768E.toInt(),
    )

    val CATPPUCCIN = Theme(
        "catppuccin", "Catppuccin Mocha",
        0xFF1E1E2E.toInt(), 0xFF252537.toInt(), 0xFF313244.toInt(), 0xFF45475A.toInt(), 0xFF2A2B3D.toInt(),
        0xFFCDD6F4.toInt(), 0xFFA6ADC8.toInt(), 0xFF6C7086.toInt(),
        0xFFCBA6F7.toInt(), 0xFF7B62A3.toInt(), 0xFF89B4FA.toInt(), 0xFFF9E2AF.toInt(), 0xFFF38BA8.toInt(),
    )

    val SOLARIZED = Theme(
        "solarized", "Solarized Dark",
        0xFF002B36.toInt(), 0xFF073642.toInt(), 0xFF0D4552.toInt(), 0xFF33505A.toInt(), 0xFF0A3641.toInt(),
        0xFF93A1A1.toInt(), 0xFF839496.toInt(), 0xFF586E75.toInt(),
        0xFF268BD2.toInt(), 0xFF1A5A87.toInt(), 0xFF2AA198.toInt(), 0xFFB58900.toInt(), 0xFFDC322F.toInt(),
    )

    val MONOKAI = Theme(
        "monokai", "Monokai",
        0xFF272822.toInt(), 0xFF2E2F29.toInt(), 0xFF3E3D32.toInt(), 0xFF49483E.toInt(), 0xFF33342D.toInt(),
        0xFFF8F8F2.toInt(), 0xFFCFCFC2.toInt(), 0xFF75715E.toInt(),
        0xFFA6E22E.toInt(), 0xFF5A7A1C.toInt(), 0xFF66D9EF.toInt(), 0xFFE6DB74.toInt(), 0xFFF92672.toInt(),
    )

    val ALL: List<Theme> = listOf(
        VAPORWAVE, CARBON, GRUVBOX, CAPPUCCINO, NORD,
        DRACULA, TOKYO_NIGHT, CATPPUCCIN, SOLARIZED, MONOKAI,
    )

    val DEFAULT: Theme = VAPORWAVE

    /** Unknown or missing id falls back to the default, so a stale pref never breaks the UI. */
    fun byId(id: String?): Theme = ALL.firstOrNull { it.id == id } ?: DEFAULT
}
