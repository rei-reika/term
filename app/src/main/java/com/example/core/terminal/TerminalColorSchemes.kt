package com.example.core.terminal

import androidx.compose.ui.graphics.Color

data class TerminalColorScheme(
    val id: String,
    val name: String,
    val background: Color,
    val foreground: Color,
    val cursor: Color,
    val selection: Color,
    val ansiColors: List<Color> // 16 standard ANSI colors (0..15)
)

object TerminalColorSchemes {

    val all: List<TerminalColorScheme> = listOf(
        TerminalColorScheme(
            id = "termvault",
            name = "TermVault Obsidian",
            background = Color(0xFF0B0F17),
            foreground = Color(0xFFE2E8F0),
            cursor = Color(0xFF10B981),
            selection = Color(0x5510B981),
            ansiColors = listOf(
                Color(0xFF1E293B), Color(0xFFF87171), Color(0xFF10B981), Color(0xFFFBBF24),
                Color(0xFF38BDF8), Color(0xFFA78BFA), Color(0xFF22D3EE), Color(0xFFE2E8F0),
                Color(0xFF475569), Color(0xFFFCA5A5), Color(0xFF34D399), Color(0xFFFDE68A),
                Color(0xFF7DD3FC), Color(0xFFC4B5FD), Color(0xFF67E8F9), Color(0xFFFFFFFF)
            )
        ),
        TerminalColorScheme(
            id = "dracula",
            name = "Dracula",
            background = Color(0xFF282A36),
            foreground = Color(0xFFF8F8F2),
            cursor = Color(0xFF50FA7B),
            selection = Color(0x5544475A),
            ansiColors = listOf(
                Color(0xFF21222C), Color(0xFFFF5555), Color(0xFF50FA7B), Color(0xFFF1FA8C),
                Color(0xFFBD93F9), Color(0xFFFF79C6), Color(0xFF8BE9FD), Color(0xFFF8F8F2),
                Color(0xFF6272A4), Color(0xFFFF6E6E), Color(0xFF69FF94), Color(0xFFFFFFA5),
                Color(0xFFD6ACFF), Color(0xFFFF92DF), Color(0xFFA4FFFF), Color(0xFFFFFFFF)
            )
        ),
        TerminalColorScheme(
            id = "nord",
            name = "Nord",
            background = Color(0xFF2E3440),
            foreground = Color(0xFFD8DEE9),
            cursor = Color(0xFF88C0D0),
            selection = Color(0x55434C5E),
            ansiColors = listOf(
                Color(0xFF3B4252), Color(0xFFBF616A), Color(0xFFA3BE8C), Color(0xFFEBCB8B),
                Color(0xFF81A1C1), Color(0xFFB48EAD), Color(0xFF88C0D0), Color(0xFFE5E9F0),
                Color(0xFF4C566A), Color(0xFFBF616A), Color(0xFFA3BE8C), Color(0xFFEBCB8B),
                Color(0xFF81A1C1), Color(0xFFB48EAD), Color(0xFF8FBCBB), Color(0xFFECEFF4)
            )
        ),
        TerminalColorScheme(
            id = "tokyo_night",
            name = "Tokyo Night",
            background = Color(0xFF1A1B26),
            foreground = Color(0xFFC0CAF5),
            cursor = Color(0xFF7AA2F7),
            selection = Color(0x5533467C),
            ansiColors = listOf(
                Color(0xFF15161E), Color(0xFFF7768E), Color(0xFF9ECE6A), Color(0xFFE0AF68),
                Color(0xFF7AA2F7), Color(0xFFBB9AF7), Color(0xFF7DCFFF), Color(0xFFA9B1D6),
                Color(0xFF414868), Color(0xFFF7768E), Color(0xFF9ECE6A), Color(0xFFE0AF68),
                Color(0xFF7AA2F7), Color(0xFFBB9AF7), Color(0xFF7DCFFF), Color(0xFFC0CAF5)
            )
        ),
        TerminalColorScheme(
            id = "gruvbox",
            name = "Gruvbox Dark",
            background = Color(0xFF282828),
            foreground = Color(0xFFEBDBB2),
            cursor = Color(0xFFFABD2F),
            selection = Color(0x55504945),
            ansiColors = listOf(
                Color(0xFF282828), Color(0xFFCC241D), Color(0xFF98971A), Color(0xFFD79921),
                Color(0xFF458588), Color(0xFFB16286), Color(0xFF689D6A), Color(0xFFA89984),
                Color(0xFF928374), Color(0xFFFB4934), Color(0xFFB8BB26), Color(0xFFFABD2F),
                Color(0xFF83A598), Color(0xFFD3869B), Color(0xFF8EC07C), Color(0xFFEBDBB2)
            )
        ),
        TerminalColorScheme(
            id = "catppuccin",
            name = "Catppuccin Mocha",
            background = Color(0xFF1E1E2E),
            foreground = Color(0xFFCDD6F4),
            cursor = Color(0xFFF5E0DC),
            selection = Color(0x5545475A),
            ansiColors = listOf(
                Color(0xFF45475A), Color(0xFFF38BA8), Color(0xFFA6E3A1), Color(0xFFF9E2AF),
                Color(0xFF89B4FA), Color(0xFFF5C2E7), Color(0xFF94E2D5), Color(0xFFBAC2DE),
                Color(0xFF585B70), Color(0xFFF38BA8), Color(0xFFA6E3A1), Color(0xFFF9E2AF),
                Color(0xFF89B4FA), Color(0xFFF5C2E7), Color(0xFF94E2D5), Color(0xFFA6ADC8)
            )
        ),
        TerminalColorScheme(
            id = "one_dark",
            name = "Atom One Dark",
            background = Color(0xFF282C34),
            foreground = Color(0xFFABB2BF),
            cursor = Color(0xFF528BFF),
            selection = Color(0x553E4451),
            ansiColors = listOf(
                Color(0xFF282C34), Color(0xFFE06C75), Color(0xFF98C379), Color(0xFFE5C07B),
                Color(0xFF61AFEF), Color(0xFFC678DD), Color(0xFF56B6C2), Color(0xFFABB2BF),
                Color(0xFF5C6370), Color(0xFFE06C75), Color(0xFF98C379), Color(0xFFE5C07B),
                Color(0xFF61AFEF), Color(0xFFC678DD), Color(0xFF56B6C2), Color(0xFFFFFFFF)
            )
        )
    )

    fun byId(id: String): TerminalColorScheme =
        all.firstOrNull { it.id == id } ?: all.first()
}
