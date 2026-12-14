package io.todu.sremote

import android.content.Context
import android.view.HapticFeedbackConstants

/** 使用系统提供的触感，遵循设备的振动开关和硬件能力。 */
internal enum class KeyboardHaptics(val title: String, val effect: Int?) {
    OFF("关闭", null),
    LIGHT("轻", HapticFeedbackConstants.CLOCK_TICK),
    STANDARD("标准", HapticFeedbackConstants.KEYBOARD_TAP),
    STRONG("强", HapticFeedbackConstants.LONG_PRESS),
}

internal data class KeyboardSettings(
    val maxKeyHeightDp: Int = 45,
    val spacingDp: Int = 4,
    val theme: KeyboardTheme = KeyboardTheme.CLOUD,
    val haptics: KeyboardHaptics = KeyboardHaptics.STANDARD,
    val instant: Boolean = false,
    val pointerSpeed: Int = 100,
    val scrollSpeed: Int = 100,
    val keepAwake: Boolean = false,
) {
    fun bounded() =
        copy(
            maxKeyHeightDp = maxKeyHeightDp.coerceIn(keyHeightRange),
            pointerSpeed = pointerSpeed.coerceIn(speedRange),
            scrollSpeed = scrollSpeed.coerceIn(speedRange),
            spacingDp = spacingDp.coerceIn(spacingRange),
        )

    companion object {
        val keyHeightRange = 32..88
        val speedRange = 25..250
        val spacingRange = 2..12
    }
}

internal class KeyboardSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("keyboard-settings-v1", Context.MODE_PRIVATE)
    private val defaults = KeyboardSettings()

    fun read(): KeyboardSettings {
        val themeName = prefs.getString("theme", null)
        val hapticsName = prefs.getString("haptics", null)
        return KeyboardSettings(
            prefs.getInt("max-key-height-dp", defaults.maxKeyHeightDp),
            prefs.getInt("spacing-dp", defaults.spacingDp),
            KeyboardTheme.entries.firstOrNull { it.name == themeName } ?: defaults.theme,
            KeyboardHaptics.entries.firstOrNull { it.name == hapticsName } ?: defaults.haptics,
            instant = prefs.getBoolean("instant", false),
            pointerSpeed = prefs.getInt("pointer-speed", 100),
            scrollSpeed = prefs.getInt("scroll-speed", 100),
            keepAwake = prefs.getBoolean("keep-awake", false),
        ).bounded()
    }

    fun save(settings: KeyboardSettings) {
        val v = settings.bounded()
        prefs
            .edit()
            .putInt("max-key-height-dp", v.maxKeyHeightDp)
            .putInt("spacing-dp", v.spacingDp)
            .putString("theme", v.theme.name)
            .putString("haptics", v.haptics.name)
            .putBoolean("instant", v.instant)
            .putInt("pointer-speed", v.pointerSpeed)
            .putInt("scroll-speed", v.scrollSpeed)
            .putBoolean("keep-awake", v.keepAwake)
            .apply()
    }
}
