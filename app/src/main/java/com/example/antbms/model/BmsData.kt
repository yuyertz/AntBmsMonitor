package com.example.antbms.model

/**
 * 蚂蚁保护板实时数据快照。
 * 由 [com.example.antbms.protocol.BmsFrameParser] 从一帧字节流解析得到。
 */
data class BmsData(
    val totalVoltage: Float = 0f,        // 总电压 V
    val current: Float = 0f,             // 实时电流 A（正=放电，负=充电）
    val power: Float = 0f,               // 实时功率 W
    val soc: Int = 0,                    // 剩余电量 %
    val remainingCapacity: Float = 0f,   // 剩余容量 Ah
    val maxCellVoltage: Float = 0f,      // 最高单体 V
    val minCellVoltage: Float = 0f,      // 最低单体 V
    val cellDiff: Float = 0f,            // 最大压差 mV
    val mosTemp: Float = 0f,             // MOS 温度 ℃
    val batteryTemp: Float = 0f,         // 电池组温度 ℃
    val cellVoltages: List<Float> = emptyList(), // 单体电压列表
    val charging: Boolean = false,
    val discharging: Boolean = false,
    val balanced: Boolean = false,       // 是否均衡中
    val mosOpen: Boolean = false,        // MOS 开关
    val overVoltage: Boolean = false,
    val underVoltage: Boolean = false,
    val overCurrent: Boolean = false,
    val overTemp: Boolean = false,
    val cellCount: Int = 0,
    val rawHex: String = ""              // 原始帧十六进制，调试用
) {
    /** 最大压差 mV：优先取协议字段，缺省时由单体电压动态计算 */
    fun diffMv(): Float {
        return if (cellDiff > 0f) cellDiff
        else if (cellVoltages.size >= 2)
            (cellVoltages.maxOrNull()!! - cellVoltages.minOrNull()!!) * 1000f
        else 0f
    }
}
