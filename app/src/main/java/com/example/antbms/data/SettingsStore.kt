package com.example.antbms.data

import android.content.Context
import android.content.SharedPreferences

class SettingsStore(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("bms_settings", Context.MODE_PRIVATE)

    companion object {
        const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        const val KEY_REFRESH_MS = "refresh_ms"
        const val KEY_OVERLAY_OPACITY = "overlay_opacity"
        const val KEY_FONT_SCALE = "font_scale"
        const val KEY_AUTO_OPEN = "auto_open_on_connect"
        const val KEY_LAST_ADDRESS = "last_address"
        const val KEY_MOCK = "mock_mode"
    }

    var overlayEnabled: Boolean
        get() = sp.getBoolean(KEY_OVERLAY_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_OVERLAY_ENABLED, v).apply()

    /** 数据刷新间隔（毫秒）：500 / 1000 / 2000 */
    var refreshMs: Long
        get() = sp.getLong(KEY_REFRESH_MS, 1000L)
        set(v) = sp.edit().putLong(KEY_REFRESH_MS, v).apply()

    /** 悬浮窗背景不透明度 40~255（越大越不透明，默认 204 ≈ 0xCC） */
    var overlayAlpha: Int
        get() = sp.getInt(KEY_OVERLAY_OPACITY, 204)
        set(v) = sp.edit().putInt(KEY_OVERLAY_OPACITY, v.coerceIn(40, 255)).apply()

    var fontScale: Float
        get() = sp.getFloat(KEY_FONT_SCALE, 1.0f)
        set(v) = sp.edit().putFloat(KEY_FONT_SCALE, v.coerceIn(0.7f, 1.8f)).apply()

    var autoOpenOnConnect: Boolean
        get() = sp.getBoolean(KEY_AUTO_OPEN, false)
        set(v) = sp.edit().putBoolean(KEY_AUTO_OPEN, v).apply()

    var lastAddress: String?
        get() = sp.getString(KEY_LAST_ADDRESS, null)
        set(v) = sp.edit().putString(KEY_LAST_ADDRESS, v).apply()

    var mockMode: Boolean
        get() = sp.getBoolean(KEY_MOCK, false)
        set(v) = sp.edit().putBoolean(KEY_MOCK, v).apply()
}
