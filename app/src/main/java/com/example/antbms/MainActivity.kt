package com.example.antbms

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.antbms.ble.BmsBleService
import com.example.antbms.data.BmsRepository
import com.example.antbms.data.ConnectionState
import com.example.antbms.data.SettingsStore
import com.example.antbms.databinding.ActivityMainBinding
import com.example.antbms.model.BmsData
import com.example.antbms.model.BmsDevice
import com.example.antbms.overlay.FloatingWindowManager
import com.example.antbms.ui.DeviceAdapter
import com.example.antbms.util.MockDataGenerator
import com.example.antbms.util.PermissionHelper
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsStore
    private val deviceAdapter = DeviceAdapter(::onDeviceClick)

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (!result.values.all { it }) {
                Toast.makeText(this, "未授予全部权限，蓝牙功能可能受限", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = SettingsStore(this)

        setupRecycler()
        setupListeners()
        loadSettings()
        observeFlows()

        requestAllPermissions()
        if (PermissionHelper.hasBluetoothPermissions(this)) {
            BmsBleService.start(this)
        }
    }

    override fun onResume() {
        super.onResume()
        binding.switchOverlay.isChecked =
            settings.overlayEnabled && PermissionHelper.canDrawOverlays(this)
    }

    private fun setupRecycler() {
        binding.rvDevices.layoutManager = LinearLayoutManager(this)
        binding.rvDevices.adapter = deviceAdapter
    }

    private fun loadSettings() {
        binding.switchAutoOpen.isChecked = settings.autoOpenOnConnect
        binding.switchMock.isChecked = settings.mockMode
        BmsRepository.setMockMode(settings.mockMode)
        binding.seekOpacity.progress = settings.overlayAlpha
        binding.seekFont.progress = (settings.fontScale * 100).toInt()

        when (settings.refreshMs) {
            500L -> binding.rgRefresh.check(R.id.rb05)
            2000L -> binding.rgRefresh.check(R.id.rb2)
            else -> binding.rgRefresh.check(R.id.rb1)
        }
    }

    private fun setupListeners() {
        binding.btnScan.setOnClickListener {
            if (PermissionHelper.hasBluetoothPermissions(this)) ensureBluetoothEnabled()
            else requestAllPermissions()
        }

        binding.switchOverlay.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                if (PermissionHelper.canDrawOverlays(this)) {
                    settings.overlayEnabled = true
                    FloatingWindowManager.get(this).show()
                } else {
                    binding.switchOverlay.isChecked = false
                    PermissionHelper.openOverlaySettings(this)
                }
            } else {
                settings.overlayEnabled = false
                FloatingWindowManager.get(this).hide()
            }
        }

        binding.switchAutoOpen.setOnCheckedChangeListener { _, checked ->
            settings.autoOpenOnConnect = checked
        }

        binding.switchMock.setOnCheckedChangeListener { _, checked ->
            settings.mockMode = checked
            BmsRepository.setMockMode(checked)
            if (checked) MockDataGenerator.reset()
        }

        binding.rgRefresh.setOnCheckedChangeListener { _, checkedId ->
            settings.refreshMs = when (checkedId) {
                R.id.rb05 -> 500L
                R.id.rb2 -> 2000L
                else -> 1000L
            }
        }

        binding.seekOpacity.setOnSeekBarChangeListener(seekListener { progress ->
            settings.overlayAlpha = progress
            FloatingWindowManager.get(this).applySettings()
        })

        binding.seekFont.setOnSeekBarChangeListener(seekListener { progress ->
            settings.fontScale = progress / 100f
            FloatingWindowManager.get(this).applySettings()
        })
    }

    private fun seekListener(onChange: (Int) -> Unit) =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(progress)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }

    private fun ensureBluetoothEnabled() {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null) { Toast.makeText(this, "本机不支持蓝牙", Toast.LENGTH_SHORT).show(); return }
        if (!adapter.isEnabled) {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        startScan()
    }

    private fun startScan() {
        val i = Intent(this, BmsBleService::class.java).setAction(BmsBleService.ACTION_START_SCAN)
        ContextCompat.startForegroundService(this, i)
    }

    private fun onDeviceClick(d: BmsDevice) {
        val i = Intent(this, BmsBleService::class.java).setAction(BmsBleService.ACTION_CONNECT)
        i.putExtra(BmsBleService.EXTRA_ADDRESS, d.address)
        ContextCompat.startForegroundService(this, i)
    }

    private fun requestAllPermissions() {
        val missing = mutableListOf<String>()
        PermissionHelper.bluetoothPermissions().forEach {
            if (ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED)
                missing.add(it)
        }
        if (PermissionHelper.needsNotificationPermission() &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) missing.add(Manifest.permission.POST_NOTIFICATIONS)
        if (missing.isNotEmpty()) permLauncher.launch(missing.toTypedArray())
    }

    private fun observeFlows() {
        lifecycleScope.launch {
            launch { BmsRepository.data.collect { renderData(it) } }
            launch { BmsRepository.connectionState.collect { renderConnection(it) } }
            launch { BmsRepository.devices.collect { deviceAdapter.submit(it) } }
            launch { BmsRepository.connectedDevice.collect { renderConnected(it) } }
        }
    }

    private fun renderData(d: BmsData) {
        binding.tvVoltage.text = fmt("%.1f", d.totalVoltage) + " V"
        binding.tvCurrent.text = currentText(d)
        binding.tvPower.text = fmt("%.0f", d.power) + " W"
        binding.tvSoc.text = "${d.soc} %"
        binding.tvCapacity.text = fmt("%.1f", d.remainingCapacity) + " Ah"
        binding.tvMaxCell.text = fmt("%.3f", d.maxCellVoltage) + " V"
        binding.tvMinCell.text = fmt("%.3f", d.minCellVoltage) + " V"
        binding.tvDiff.text = fmt("%.0f", d.diffMv()) + " mV"
        binding.tvMosTemp.text = fmt("%.0f", d.mosTemp) + " ℃"
        binding.tvBatTemp.text = fmt("%.0f", d.batteryTemp) + " ℃"
        binding.tvMosStatus.text = if (d.mosOpen) "MOS 开" else "MOS 关"
        binding.tvAlarm.text = alarmText(d)
        binding.cellChart.submit(d)
    }

    private fun renderConnection(s: ConnectionState) {
        val color = when (s) {
            ConnectionState.CONNECTED -> ContextCompat.getColor(this, R.color.normal_green)
            ConnectionState.CONNECTING, ConnectionState.SCANNING ->
                ContextCompat.getColor(this, R.color.accent_cyan)
            ConnectionState.DISCONNECTED -> ContextCompat.getColor(this, R.color.discharge_orange)
            else -> ContextCompat.getColor(this, R.color.gray_text)
        }
        binding.dotConnection.backgroundTintList = ColorStateList.valueOf(color)
        binding.tvConnectionStatus.text = when (s) {
            ConnectionState.CONNECTED -> "已连接"
            ConnectionState.CONNECTING -> "连接中…"
            ConnectionState.SCANNING -> "扫描中…"
            ConnectionState.DISCONNECTED -> "已断开，等待重连"
            else -> "空闲"
        }
    }

    private fun renderConnected(d: BmsDevice?) {
        binding.tvConnectedDevice.text =
            d?.let { "${it.name}  ${it.address}" } ?: "未连接设备"
    }

    private fun currentText(d: BmsData): String = when {
        d.charging -> "充电 " + fmt("%.1f", abs(d.current)) + " A"
        d.discharging -> "放电 " + fmt("%.1f", d.current) + " A"
        else -> "0.0 A"
    }

    private fun alarmText(d: BmsData): String {
        val list = mutableListOf<String>()
        if (d.overVoltage) list.add("过压")
        if (d.underVoltage) list.add("欠压")
        if (d.overCurrent) list.add("过流")
        if (d.overTemp) list.add("高温")
        return if (list.isEmpty()) "正常" else list.joinToString(" ")
    }

    private fun fmt(format: String, v: Float) = String.format(Locale.US, format, v)
}
