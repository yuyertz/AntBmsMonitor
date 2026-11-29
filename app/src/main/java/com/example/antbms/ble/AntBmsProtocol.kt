package com.example.antbms.ble

import java.util.UUID

/**
 * 蚂蚁保护板（ANT BMS）通信协议常量。
 *
 * ⚠️ 蚂蚁保护板有多个固件批次，指令与字节偏移不完全一致。
 * 本类集中管理「指令帧」与「字段偏移」，换批次时优先只改这里 + BmsFrameParser。
 *
 * ── 常见蓝牙模块形态 ──
 * 1) BLE 透传模块（HM-10 / JDY-08 / CC2541 / 安信可）：
 *    服务 0xFFE0，读写特征 0xFFE1（带 Notify）。
 * 2) 经典蓝牙 SPP：00001101-0000-1000-8000-00805F9B34FB。
 */
object AntBmsProtocol {

    // ── BLE 串口透传服务（HM-10 风格，兼容绝大多数蚂蚁保护板外挂模块）──
    val SERVICE_UUID: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val CHAR_WRITE_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    val CHAR_NOTIFY_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")

    // 经典蓝牙 SPP
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

    /**
     * 查询实时数据指令。
     * 老版协议：DB DB 00 00 00 00
     * 新版 / Modbus 风格：5A 5A 00 00 00 00，或带 CRC 的更长的帧。
     * 板子无响应时优先替换这组字节。
     */
    val CMD_READ_STATUS_OLD: ByteArray =
        byteArrayOf(0xDB.toByte(), 0xDB.toByte(), 0x00, 0x00, 0x00, 0x00)
    val CMD_READ_STATUS_NEW: ByteArray =
        byteArrayOf(0x5A.toByte(), 0x5A.toByte(), 0x00, 0x00, 0x00, 0x00)

    /** 当前使用的查询指令（可在设置里切换） */
    var activeCommand: ByteArray = CMD_READ_STATUS_OLD

    // ── 响应帧字段偏移（老版 140 字节帧，0 起始）──
    // 响应头常见为 DD 5A 01 02；不同批次第 2/3 字节与帧长可能不同。
    const val FRAME_LENGTH = 140
    const val HEADER_0 = 0xDD.toByte()
    const val HEADER_1 = 0x5A.toByte()
    const val HEADER_2 = 0x01.toByte()
    const val HEADER_3 = 0x02.toByte()

    const val OFF_TOTAL_VOLTAGE = 4   // 总电压：2 字节大端，×0.1 → V
    const val OFF_CURRENT = 70        // 电流：4 字节大端有符号，×0.1 → A
    const val OFF_SOC = 74            // 剩余电量：1 字节 0~100 %
    const val OFF_CAPACITY = 75       // 剩余容量：2 字节大端，×0.1 → Ah
    const val OFF_CELL_START = 6      // 单体电压起始：每格 2 字节，×0.001 → V
    const val CELL_COUNT_MAX = 24     // 最多单体数
    const val OFF_MOS_TEMP = 91       // MOS 温度：1 字节有符号 ℃
    const val OFF_BAT_TEMP = 92       // 电池组温度：1 字节有符号 ℃
    const val OFF_MOS_STATUS = 93     // MOS 开关 / 均衡状态位
    const val OFF_ALARM = 94          // 告警状态位

    const val CELL_VOLTAGE_SCALE = 0.001f
    const val TOTAL_VOLTAGE_SCALE = 0.1f
    const val CURRENT_SCALE = 0.1f
    const val CAPACITY_SCALE = 0.1f

    /**
     * 校验和：老版为「前 N-1 字节累加取低 8 位，最后一字节为校验值」。
     * 不同固件可能用 CRC16 / 补码，若解析数据乱跳，优先检查这里。
     */
    fun verifyChecksum(frame: ByteArray): Boolean {
        if (frame.size < FRAME_LENGTH) return false
        var sum = 0
        for (i in 0 until FRAME_LENGTH - 1) sum += (frame[i].toInt() and 0xFF)
        return (sum and 0xFF) == (frame[FRAME_LENGTH - 1].toInt() and 0xFF)
    }
}
