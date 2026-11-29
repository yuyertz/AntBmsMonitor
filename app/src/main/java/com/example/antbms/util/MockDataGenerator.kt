package com.example.antbms.util

import com.example.antbms.model.BmsData
import kotlin.math.abs
import kotlin.math.sin

/** 模拟数据生成器：无真机时调试悬浮窗 UI */
object MockDataGenerator {

    private var tick = 0f
    private var soc = 82f
    private const val CELL_COUNT = 14
    private const val BASE_VOLTAGE = 53.2f

    fun next(): BmsData {
        tick += 1f
        val v = BASE_VOLTAGE + sin(tick / 40f) * 0.15f
        val load = abs(sin(tick / 30f)) * 6f
        val current = if (tick.toInt() % 600 < 300) load else -load * 0.7f
        soc = (soc + (if (current > 0) -0.02f else 0.02f)).coerceIn(0f, 100f)

        val cells = (0 until CELL_COUNT).map { i ->
            (v / CELL_COUNT) + sin((tick + i * 3) / 20f) * 0.008f + (i % 3) * 0.001f
        }
        val maxC = cells.maxOrNull() ?: 0f
        val minC = cells.minOrNull() ?: 0f

        return BmsData(
            totalVoltage = v,
            current = current,
            power = v * current,
            soc = soc.toInt(),
            remainingCapacity = 48.0f * soc / 100f,
            maxCellVoltage = maxC,
            minCellVoltage = minC,
            cellDiff = (maxC - minC) * 1000f,
            mosTemp = 32f + abs(sin(tick / 100f)) * 8f,
            batteryTemp = 28f + abs(sin(tick / 120f)) * 5f,
            cellVoltages = cells,
            charging = current < -0.5f,
            discharging = current > 0.5f,
            balanced = tick.toInt() % 240 < 60,
            mosOpen = true,
            cellCount = CELL_COUNT,
            rawHex = ""
        )
    }

    fun reset() { tick = 0f; soc = 82f }
}
