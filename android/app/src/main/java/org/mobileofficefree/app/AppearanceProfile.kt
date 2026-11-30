package org.mobileofficefree.app

/** One named workspace appearance. Names are stored separately and may contain any punctuation. */
internal data class AppearanceProfile(
    val look: String,
    val mode: ThemeMode,
    val accent: Int,
    val tint: Int,
    val roundness: Int,
    val compact: Boolean,
    val typeSize: UiTypeSize,
    val toolLabels: Boolean = true,
    val homeLayout: HomeLayout = HomeLayout.LIST,
) {
    fun encode() = listOf(look, mode.name, accent, tint, roundness, compact, typeSize.name, toolLabels, homeLayout.name).joinToString("|")

    companion object {
        /** Reads a saved record; records of seven fields (before tool names and the home layout were kept) still load. */
        fun decode(value: String): AppearanceProfile? {
            val parts = value.split('|')
            if (parts.size != 7 && parts.size != 9) return null
            val look = parts[0]
            if (look != ThemeSettings.CUSTOM && look != ThemeSettings.PHONE && ThemePreset.entries.none { it.name == look }) return null
            val toolLabels = if (parts.size == 9) parts[7].toBooleanStrictOrNull() ?: return null else true
            val homeLayout = if (parts.size == 9) HomeLayout.entries.firstOrNull { it.name == parts[8] } ?: return null else HomeLayout.LIST
            return AppearanceProfile(
                look, ThemeMode.entries.firstOrNull { it.name == parts[1] } ?: return null,
                parts[2].toIntOrNull() ?: return null, parts[3].toIntOrNull() ?: return null,
                parts[4].toIntOrNull()?.takeIf { it in 0..2 } ?: return null,
                parts[5].toBooleanStrictOrNull() ?: return null,
                UiTypeSize.entries.firstOrNull { it.name == parts[6] } ?: return null,
                toolLabels, homeLayout,
            )
        }
    }
}
