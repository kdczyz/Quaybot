package com.dsh.remote.ui.screens.chat

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import kotlin.math.roundToInt

/**
 * 思考动效的本地偏好：纯 UI 个性化设置，不进网关设置协议。
 * 默认 01-neural-pulse / 7×7 / 粒子系数 1.0（与聊天里原有的红色神经网络脉冲一致）。
 * SharedPreferences 持久化，Compose State 承载，设置页改动后聊天轨迹立即跟随。
 */
internal object ThinkingEffectPrefs {
    private const val PREFS = "dsh_thinking_effect"
    private const val KEY_PRESET = "preset"
    private const val KEY_GRID = "gridSize"
    private const val KEY_SCALE = "particleScale"
    private const val DEFAULT = "01-neural-pulse"
    const val DEFAULT_GRID = 7
    const val DEFAULT_SCALE = 1.0f

    // Compose 可观察的偏好；首个可组合项读取前由 init(context) 注入真实值。
    val presetId = mutableStateOf(DEFAULT)
    val gridSize = mutableStateOf(DEFAULT_GRID)
    val particleScale = mutableStateOf(DEFAULT_SCALE)

    private var inited = false

    fun init(context: Context) {
        if (inited) return
        inited = true
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        presetId.value = normalize(sp.getString(KEY_PRESET, DEFAULT))
        gridSize.value = normalizeGrid(sp.getInt(KEY_GRID, DEFAULT_GRID))
        particleScale.value = normalizeScale(sp.getFloat(KEY_SCALE, DEFAULT_SCALE))
    }

    fun normalize(raw: String?): String =
        if (ThinkingEffects.PRESETS.any { it.id == raw }) raw!! else DEFAULT

    /** 网格密度：5..13 的奇数。 */
    fun normalizeGrid(raw: Int): Int {
        val v = raw.coerceIn(5, 13)
        return if (v % 2 == 1) v else if (v < 13) v + 1 else v - 1
    }

    /** 粒子大小系数：0.6..1.6。 */
    fun normalizeScale(raw: Float): Float = raw.coerceIn(0.6f, 1.6f)

    fun set(context: Context, id: String) {
        val normalized = normalize(id)
        presetId.value = normalized
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PRESET, normalized).apply()
    }

    fun setGrid(context: Context, size: Int) {
        val normalized = normalizeGrid(size)
        gridSize.value = normalized
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_GRID, normalized).apply()
    }

    fun setScale(context: Context, scale: Float) {
        val normalized = normalizeScale(scale)
        particleScale.value = normalized
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_SCALE, normalized).apply()
    }
}
