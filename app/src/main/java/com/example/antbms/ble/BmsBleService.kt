package com.example.antbms.ble

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.antbms.MainActivity
import com.example.antbms.R
import com.example.antbms.data.BmsRepository
import com.example.antbms.data.ConnectionState
import com.example.antbms.data.SettingsStore
import com.example.antbms.model.BmsDevice
import com.example.antbms.overlay.FloatingWindowManager
import com.example.antbms.protocol.BmsFrameParser
import com.example.antbms.util.MockDataGenerator
import com.example.antbms.util.PermissionHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import java.util.UUID

class BmsBleService : Service() {

    companion object {
        const val CHANNEL_ID = "bms_bt_channel"
        const val NOTIF_ID = 1001
        const val ACTION_START_SCAN = "com.example.antbms.action.START_SCAN"
        const val ACTION_CONNECT = "com.example.antbms.action.CONNECT"
        const val ACTION_DISCONNECT = "com.example.antbms.action.DISCONNECT"
        const val EXTRA_ADDRESS = "extra_address"

        fun start(context: Context) {
            val i = Intent(context, BmsBleService::class.java)
            ContextCompat.startForegroundService(context, i)
        }
    }

    private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private val btAdapter: BluetoothAdapter? by lazy {
        (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null

    private val settings by lazy { SettingsStore(this) }
    private var targetAddress: String? = null
    private var reconnectAttempts = 0

    private val scanResults = LinkedHashMap<String, BmsDevice>()

    // ── 轮询任务：定时发送查询指令 ──
    private val pollRunnable = object : Runnable {
        override fun run() {
            sendQuery()
            handler.postDelayed(this, settings.refreshMs)
        }
    }

    // ── 模拟模式任务 ──
    private val mockRunnable = object : Runnable {
        override fun run() {
            if (BmsRepository.isMockMode()) BmsRepository.updateData(MockDataGenerator.next())
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIF_ID, buildNotification("正在初始化…"))
        BmsRepository.setConnectionState(ConnectionState.IDLE)

        // 订阅悬浮窗发来的断开指令
        scope.launch {
            BmsRepository.disconnectRequests.collect { disconnect() }
        }

        handler.post(mockRunnable)

        // 若上次连过，自动重连（后台被杀后 START_STICKY 也会走这里）
        targetAddress = settings.lastAddress
        if (targetAddress != null) {
            handler.postDelayed({ targetAddress?.let { connect(it) } }, 1500)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SCAN -> startScan()
            ACTION_CONNECT -> intent.getStringExtra(EXTRA_ADDRESS)?.let { connect(it) }
            ACTION_DISCONNECT -> disconnect()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        disconnect()
        scope.cancel()
        super.onDestroy()
    }

    // ══════════════ 扫描 ══════════════
    private val bleScanner = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val d = BmsDevice(
                result.device.name ?: "未知设备",
                result.device.address,
                result.rssi,
                true
            )
            updateDeviceList(d)
        }
        override fun onScanFailed(errorCode: Int) {
            BmsRepository.setConnectionState(ConnectionState.DISCONNECTED)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startScan() {
        if (!hasBtPermissions()) return
        val adapter = btAdapter ?: return
        if (!adapter.isEnabled) return

        scanResults.clear()
        BmsRepository.setDevices(emptyList())
        BmsRepository.setConnectionState(ConnectionState.SCANNING)

        val scanner = adapter.bluetoothLeScanner ?: return
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, scanSettings, bleScanner)
        handler.postDelayed({
            scanner.stopScan(bleScanner)
            if (BmsRepository.connectionState.value == ConnectionState.SCANNING)
                BmsRepository.setConnectionState(ConnectionState.IDLE)
        }, 12_000L)
    }

    private fun updateDeviceList(d: BmsDevice) {
        scanResults[d.address] = d
        val sorted = scanResults.values.sortedByDescending { isLikelyAnt(it.name) }
        BmsRepository.setDevices(sorted)
    }

    private fun isLikelyAnt(name: String): Boolean =
        listOf("ANT", "BMS", "蚂蚁", "JDY", "HM-", "HMSoft", "BT05", "BT06")
            .any { name.uppercase().contains(it.uppercase()) }

    // ══════════════ 连接 ══════════════
    @SuppressLint("MissingPermission")
    private fun connect(address: String) {
        if (!hasBtPermissions()) return
        targetAddress = address
        settings.lastAddress = address
        disconnectGatt()
        reconnectAttempts = 0
        BmsRepository.setConnectionState(ConnectionState.CONNECTING)
        updateNotification(null)

        val device = btAdapter?.getRemoteDevice(address) ?: run {
            BmsRepository.setConnectionState(ConnectionState.DISCONNECTED)
            return
        }

        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        else
            device.connectGatt(this, false, gattCallback)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                reconnectAttempts = 0
                gatt.requestMtu(247)
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                onDisconnected()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { onDisconnected(); return }

            var w = gatt.getService(AntBmsProtocol.SERVICE_UUID)
                ?.getCharacteristic(AntBmsProtocol.CHAR_WRITE_UUID)
            var n = gatt.getService(AntBmsProtocol.SERVICE_UUID)
                ?.getCharacteristic(AntBmsProtocol.CHAR_NOTIFY_UUID)

            // 标准服务找不到时，遍历所有特征找「可写 + 可通知」（兼容不同模块）
            if (w == null || n == null) {
                for (s in gatt.services) {
                    for (c in s.characteristics) {
                        val props = c.properties
                        if (w == null && (props and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 ||
                                props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)) w = c
                        if (n == null && (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)) n = c
                    }
                }
            }

            if (w == null || n == null) { onDisconnected(); return }

            writeChar = w
            notifyChar = n

            gatt.setCharacteristicNotification(n, true)
            n.getDescriptor(CCCD_UUID)?.let { desc ->
                desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(desc)
            }

            BmsRepository.setConnectionState(ConnectionState.CONNECTED)
            val dev = BmsDevice(
                gatt.device.name ?: "ANT BMS",
                gatt.device.address, 0, true
            )
            BmsRepository.setConnectedDevice(dev)
            updateNotification(dev.name)

            // 自动开悬浮窗
            if (settings.autoOpenOnConnect &&
                PermissionHelper.canDrawOverlays(this@BmsBleService)) {
                FloatingWindowManager.get(this@BmsBleService).show()
            }

            // 开始轮询
            handler.removeCallbacks(pollRunnable)
            handler.postDelayed(pollRunnable, 300)
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != notifyChar?.uuid) return
            characteristic.value?.let { v ->
                BmsFrameParser.feed(v)?.let { BmsRepository.updateData(it) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendQuery() {
        val g = gatt ?: return
        val c = writeChar ?: return
        c.value = AntBmsProtocol.activeCommand
        c.writeType =
            if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        g.writeCharacteristic(c)
    }

    private fun onDisconnected() {
        writeChar = null
        notifyChar = null
        gatt?.close()
        gatt = null
        BmsRepository.setConnectionState(ConnectionState.DISCONNECTED)
        BmsRepository.setConnectedDevice(null)
        updateNotification(null)
        handler.removeCallbacks(pollRunnable)

        // 自动重连（逐步退避，最长 60s）
        val addr = targetAddress
        if (addr != null) {
            reconnectAttempts++
            val delay = minOf(reconnectAttempts, 60) * 1000L
            handler.postDelayed({ connect(addr) }, delay)
        }
    }

    private fun disconnect() {
        targetAddress = null
        handler.removeCallbacks(pollRunnable)
        disconnectGatt()
        BmsRepository.setConnectionState(ConnectionState.DISCONNECTED)
        BmsRepository.setConnectedDevice(null)
        updateNotification(null)
    }

    @SuppressLint("MissingPermission")
    private fun disconnectGatt() {
        writeChar = null
        notifyChar = null
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    // ══════════════ 权限 / 通知 ══════════════
    private fun hasBtPermissions(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        else true

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID, getString(R.string.channel_bt_name), NotificationManager.IMPORTANCE_LOW
            )
            ch.description = getString(R.string.channel_bt_desc)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectPi = PendingIntent.getService(
            this, 1, Intent(this, BmsBleService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(pi)
            .addAction(0, "断开", disconnectPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(deviceName: String?) {
        val text = when (BmsRepository.connectionState.value) {
            ConnectionState.CONNECTED -> getString(R.string.notif_connected, deviceName ?: "")
            ConnectionState.CONNECTING -> getString(R.string.notif_connecting)
            else -> getString(R.string.notif_disconnected)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }
}
