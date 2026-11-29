package com.example.antbms.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.example.antbms.model.BmsData

/** 单体电压柱状图：绿色普通、红色最高、青色最低 */
class CellChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var data: BmsData? = null

    fun submit(d: BmsData) { data = d; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = data ?: return
        val cells = d.cellVoltages
        if (cells.isEmpty()) return

        val w = width.toFloat()
        val h = height.toFloat()
        val gap = 4f
        val barW = (w - gap * (cells.size + 1)) / cells.size
        val maxV = d.maxCellVoltage
        val minV = d.minCellVoltage
        val range = (maxV - minV).coerceAtLeast(0.001f)

        for ((i, v) in cells.withIndex()) {
            val norm = ((v - minV) / range).coerceIn(0.15f, 1f)
            val barH = h * norm
            val left = gap + i * (barW + gap)
            val top = h - barH
            paint.color = when {
                v == maxV -> Color.rgb(244, 67, 54)
                v == minV -> Color.rgb(0, 188, 212)
                else -> Color.rgb(76, 175, 80)
            }
            canvas.drawRoundRect(left, top, left + barW, h, 4f, 4f, paint)
        }
    }
}
