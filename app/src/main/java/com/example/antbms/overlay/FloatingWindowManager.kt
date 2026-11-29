package com.example.antbms.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import com.example.antbms.R
import com.example.antbms.data.BmsRepository
import com.example.antbms.data.SettingsStore
import com.example.antbms.model.BmsData
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import java.util.Locale

/**
 * 全局悬浮窗管理器。
 * 双形态：迷你胶囊态 / 展开详情态；支持拖拽、点击切形态、长按锁定、左右边缘吸附。
 */
class FloatingWindowManager private constructor(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val settings = SettingsStore(context)
    private val inflater = LayoutInflater.from(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var currentView: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var isDetail = false
    private var isLocked = false

    private val valueViews = mutableListOf<TextView>()
    private val baseSizes = mutableMapOf<Int, Float>()
    private var observing = false

    private val valueIds = setOf(
        R.id.tvVoltage, R.id.tvCurrent, R.id.tvPower, R.id.tvSoc, R.id.tvCapacity,
        R.id.tvMaxCell, R.id.tvMinCell, R.id.tvDiff, R.id.tvMosTemp, R.id.tvBatTemp,
        R.id.tvMosStatus, R.id.tvBalanced, R.id.tvAlarm
    )

    companion object {
        @Volatile private var instance: FloatingWindowManager? = null
        fun get(context: Context): FloatingWindowManager =
            instance ?: synchronized(this) {
                instance ?: FloatingWindowManager(context.applicationContext).also { instance = it }
            }
    }

    val isShowing: Boolean get() = currentView != null

    fun show() {
        if (isShowing) return
        isDetail = false
        val v = inflater.inflate(R.layout.overlay_capsule, null)
        addView(v)
        currentView = v
        bind(v, false)
        startObserving()
        updateValues(BmsRepository.data.value)
    }

    fun hide() {
        currentView?.let { removeView(it) }
        currentView = null
        valueViews.clear()
        baseSizes.clear()
    }

    fun toggleSize() {
        val old = currentView ?: return
        isDetail = !isDetail
        val newView = inflater.inflate(
            if (isDetail) R.layout.overlay_detail else R.layout.overlay_capsule, null
        )
        val oldLp = lp
        removeView(old)
        addView(newView)
        if (oldLp != null && lp != null) {
            lp!!.x = oldLp.x
            lp!!.y = oldLp.y
            wm.updateViewLayout(newView, lp!!)
        }
        currentView = newView
        valueViews.clear()
        baseSizes.clear()
        bind(newView, isDetail)
        updateValues(BmsRepository.data.value)
    }

    /** 透明度 / 字号改变后，重新应用到当前视图 */
    fun applySettings() {
        currentView?.let { v ->
            applyStyle(v)
            applyFontScale()
        }
    }

    // ── 添加/移除 ──
    @SuppressLint("InlinedApi")
    private fun addView(v: View) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 0
        params.y = 240
        lp = params
        wm.addView(v, params)
    }

    private fun removeView(v: View) = runCatching { wm.removeView(v) }

    private fun bind(v: View, detail: Boolean) {
        applyStyle(v)
        collectValueViews(v)
        applyFontScale()
        attachTouch(v)
        applyLockVisual()

        if (detail) {
            v.findViewById<View>(R.id.tvHide).setOnClickListener { hide() }
            v.findViewById<View>(R.id.tvDisconnect).setOnClickListener {
                BmsRepository.requestDisconnect()
            }
        }
    }

    private fun collectValueViews(v: View) {
        valueIds.forEach { id ->
            v.findViewById<TextView>(id)?.let { valueViews.add(it) }
        }
    }

    private fun applyStyle(v: View) {
        v.background?.alpha = settings.overlayAlpha
    }

    private fun applyFontScale() {
        val scale = settings.fontScale
        valueViews.forEach { tv ->
            val base = baseSizes.getOrPut(tv.id) { tv.textSize }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * scale)
        }
    }

    private fun applyLockVisual() {
        currentView?.findViewById<View>(R.id.tvLock)?.visibility =
            if (isLocked) View.VISIBLE else View.GONE
    }

    // ── 手势：拖拽 / 点击切形态 / 长按锁定 ──
    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(v: View) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var downX = 0
        var downY = 0
        var moved = false
        var longPressFired = false

        val longPress = Runnable {
            if (!moved) {
                longPressFired = true
                isLocked = !isLocked
                buzz()
                applyLockVisual()
            }
        }

        v.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX; downRawY = ev.rawY
                    val p = lp ?: return@setOnTouchListener false
                    downX = p.x; downY = p.y
                    moved = false; longPressFired = false
                    v.postDelayed(longPress, 500)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX; val dy = ev.rawY - downRawY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                    if (moved && !isLocked) {
                        v.removeCallbacks(longPress)
                        val p = lp ?: return@setOnTouchListener false
                        p.x = downX + dx.toInt()
                        p.y = downY + dy.toInt()
                        wm.updateViewLayout(v, p)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    if (moved) snapToEdge()
                    else if (!longPressFired) toggleSize()
                    true
                }
                MotionEvent.ACTION_CANCEL -> { v.removeCallbacks(longPress); true }
                else -> false
            }
        }
    }

    private fun snapToEdge() {
        val v = currentView ?: return
        val p = lp ?: return
        val screenW = context.resources.displayMetrics.widthPixels
        val centerX = p.x + v.width / 2
        p.x = if (centerX < screenW / 2) 0 else (screenW - v.width).coerceAtLeast(0)
        wm.updateViewLayout(v, p)
    }

    private fun buzz() {
        val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26)
            vib.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
        else @Suppress("DEPRECATION") vib.vibrate(30)
    }

    // ── 数据订阅与刷新 ──
    private fun startObserving() {
        if (observing) return
        observing = true
        scope.launch {
            BmsRepository.data.collectLatest { d -> updateValues(d) }
        }
    }

    private fun updateValues(d: BmsData) {
        val v = currentView ?: return
        setText(v, R.id.tvVoltage, String.format(Locale.US, "%.1fV", d.totalVoltage))
        setText(v, R.id.tvCurrent, currentText(d))
        setText(v, R.id.tvSoc, "${d.soc}%")
        setText(v, R.id.tvDiff, String.format(Locale.US, "%.0fmV", d.diffMv()))
        setText(v, R.id.tvPower, String.format(Locale.US, "%.0fW", d.power))
        setText(v, R.id.tvCapacity, String.format(Locale.US, "%.1fAh", d.remainingCapacity))
        setText(v, R.id.tvMaxCell, String.format(Locale.US, "%.3fV", d.maxCellVoltage))
        setText(v, R.id.tvMinCell, String.format(Locale.US, "%.3fV", d.minCellVoltage))
        setText(v, R.id.tvMosTemp, String.format(Locale.US, "%.0f℃", d.mosTemp))
        setText(v, R.id.tvBatTemp, String.format(Locale.US, "%.0f℃", d.batteryTemp))
        setText(v, R.id.tvMosStatus, if (d.mosOpen) "MOS 开" else "MOS 关")
        setText(v, R.id.tvBalanced, if (d.balanced) "均衡中" else "空闲")
        setText(v, R.id.tvAlarm, alarmText(d))

        val alarm = d.overVoltage || d.underVoltage || d.overCurrent || d.overTemp
        val normal = context.getColor(R.color.normal_green)
        val orange = context.getColor(R.color.discharge_orange)
        val cyan = context.getColor(R.color.accent_cyan)
        val red = context.getColor(R.color.warn_red)

        colorOf(v, R.id.tvVoltage, if (alarm) red else normal)
        colorOf(v, R.id.tvCurrent,
            if (d.charging) cyan else if (abs(d.current) > 20f) orange else normal)
        colorOf(v, R.id.tvSoc,
            if (d.soc <= 20) red else if (d.soc <= 40) orange else normal)
        colorOf(v, R.id.tvDiff,
            if (d.diffMv() > 200f) red else if (d.diffMv() > 100f) orange else normal)
        colorOf(v, R.id.tvAlarm, if (alarm) red else normal)
    }

    private fun currentText(d: BmsData): String = when {
        d.charging -> String.format(Locale.US, "充 %.1fA", abs(d.current))
        d.discharging -> String.format(Locale.US, "放 %.1fA", d.current)
        else -> "0.0A"
    }

    private fun alarmText(d: BmsData): String {
        val list = mutableListOf<String>()
        if (d.overVoltage) list.add("过压")
        if (d.underVoltage) list.add("欠压")
        if (d.overCurrent) list.add("过流")
        if (d.overTemp) list.add("高温")
        return if (list.isEmpty()) "正常" else list.joinToString(" ")
    }

    private fun setText(v: View, id: Int, text: String) {
        v.findViewById<TextView>(id)?.text = text
    }

    private fun colorOf(v: View, id: Int, c: Int) =
        v.findViewById<TextView>(id)?.setTextColor(c)
}
