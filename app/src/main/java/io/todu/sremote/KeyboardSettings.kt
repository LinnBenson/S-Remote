package io.todu.sremote

import android.content.Context

internal data class KeyboardSettings(
    val maxKeyHeightDp: Int = 45,
    val spacingDp: Int = 4,
    val theme: KeyboardTheme = KeyboardTheme.CLOUD,
) {
    fun bounded() =
        copy(
            maxKeyHeightDp = maxKeyHeightDp.coerceIn(keyHeightRange),
            spacingDp = spacingDp.coerceIn(spacingRange),
        )

    companion object {
        val keyHeightRange = 32..88
        val spacingRange = 2..12
    }
}

internal class KeyboardSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("keyboard-settings-v1", Context.MODE_PRIVATE)
    private val defaults = KeyboardSettings()

    fun read(): KeyboardSettings {
        val themeName = prefs.getString("theme", null)
        return KeyboardSettings(
            prefs.getInt("max-key-height-dp", defaults.maxKeyHeightDp),
            prefs.getInt("spacing-dp", defaults.spacingDp),
            KeyboardTheme.entries.firstOrNull { it.name == themeName } ?: defaults.theme,
        ).bounded()
    }

    fun save(settings: KeyboardSettings) {
        val v = settings.bounded()
        prefs
            .edit()
            .putInt("max-key-height-dp", v.maxKeyHeightDp)
            .putInt("spacing-dp", v.spacingDp)
            .putString("theme", v.theme.name)
            .apply()
    }
}
