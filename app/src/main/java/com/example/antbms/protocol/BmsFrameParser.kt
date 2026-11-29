package com.example.antbms.protocol

import com.example.antbms.ble.AntBmsProtocol
import com.example.antbms.model.BmsData
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * 蚂蚁保护板响应帧解析器。
 *
 * 设计要点：把「从字节流里取字段」全部集中在此类。
 * 换固件批次时，优先只改 AntBmsProtocol 里的 OFF_* 偏移与缩放系数。
 *
 * ⚠️ 下方偏移基于常见老版 140 字节帧（头 DD 5A 01 02）。
 * 若响应头不是 DD 5A 或帧长不是 140，先改 AntBmsProtocol 常量。
 */
object BmsFrameParser {

    private val buffer = ByteArrayOutputStream()
    private val lock = Any()

    /** 喂入一块字节流：做帧头对齐 + 凑满整帧，解析成功返回 BmsData，否则 null */
    fun feed(bytes: ByteArray): BmsData? = synchronized(lock) {
        bytes.forEach { b -> buffer.write(b.toInt()) }
        val data = buffer.toByteArray()

        // 找帧头
        var start = -1
        for (i in 0 until data.size - 1) {
            if (data[i] == AntBmsProtocol.HEADER_0 && data[i + 1] == AntBmsProtocol.HEADER_1) {
                start = i
                break
            }
        }
        if (start < 0) {
            val keep = if (data.size > 2) data.copyOfRange(data.size - 2, data.size) else data
            buffer.reset(); buffer.write(keep)
            return null
        }

        val rest = data.copyOfRange(start, data.size)
        if (rest.size < AntBmsProtocol.FRAME_LENGTH) {
            buffer.reset(); buffer.write(rest)
            return null
        }

        val frame = rest.copyOfRange(0, AntBmsProtocol.FRAME_LENGTH)
        val leftover = rest.copyOfRange(AntBmsProtocol.FRAME_LENGTH, rest.size)
        buffer.reset(); buffer.write(leftover)
        parse(frame)
    }

    /** 解析一帧完整报文 */
    fun parse(frame: ByteArray): BmsData? {
        if (frame.size < AntBmsProtocol.FRAME_LENGTH) return null
        if (frame[0] != AntBmsProtocol.HEADER_0 || frame[1] != AntBmsProtocol.HEADER_1) return null

        return try {
            val p = AntBmsProtocol
            val totalVoltage = readU16(frame, p.OFF_TOTAL_VOLTAGE) * p.TOTAL_VOLTAGE_SCALE
            val current = readS32(frame, p.OFF_CURRENT) * p.CURRENT_SCALE
            val soc = (frame[p.OFF_SOC].toInt() and 0xFF)
            val capacity = readU16(frame, p.OFF_CAPACITY) * p.CAPACITY_SCALE

            // 单体电压：最多 24 格，每格 2 字节
            val cells = ArrayList<Float>()
            for (i in 0 until p.CELL_COUNT_MAX) {
                val off = p.OFF_CELL_START + i * 2
                if (off + 1 >= frame.size) break
                val v = readU16(frame, off) * p.CELL_VOLTAGE_SCALE
                if (v > 0f) cells.add(v)
            }
            val maxCell = cells.maxOrNull() ?: 0f
            val minCell = cells.minOrNull() ?: 0f
            val cellDiff = if (cells.size >= 2) (maxCell - minCell) * 1000f else 0f

            val mosTemp = frame[p.OFF_MOS_TEMP].toFloat()
            val batTemp = frame[p.OFF_BAT_TEMP].toFloat()

            // 状态位解析（不同批次位定义不同，在此调整）
            val mosStatus = frame[p.OFF_MOS_STATUS].toInt() and 0xFF
            val alarm = frame[p.OFF_ALARM].toInt() and 0xFF

            BmsData(
                totalVoltage = totalVoltage,
                current = current,
                power = totalVoltage * current,
                soc = soc.coerceIn(0, 100),
                remainingCapacity = capacity,
                maxCellVoltage = maxCell,
                minCellVoltage = minCell,
                cellDiff = cellDiff,
                mosTemp = mosTemp,
                batteryTemp = batTemp,
                cellVoltages = cells,
                charging = current < -0.5f,
                discharging = current > 0.5f,
                balanced = (mosStatus and 0x04) != 0,
                mosOpen = (mosStatus and 0x01) != 0,
                overVoltage = (alarm and 0x01) != 0,
                underVoltage = (alarm and 0x02) != 0,
                overCurrent = (alarm and 0x04) != 0,
                overTemp = (alarm and 0x08) != 0,
                cellCount = cells.size,
                rawHex = frame.toHex()
            )
        } catch (e: Exception) {
            null
        }
    }

    fun reset() = synchronized(lock) { buffer.reset() }

    private fun readU16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun readS32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun ByteArray.toHex(): String =
        joinToString(" ") { b -> String.format(Locale.US, "%02X", b.toInt() and 0xFF) }
}
