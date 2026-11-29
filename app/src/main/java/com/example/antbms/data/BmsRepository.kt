package com.example.antbms.data

import com.example.antbms.model.BmsData
import com.example.antbms.model.BmsDevice
import kotlinx.coroutines.flow.*

enum class ConnectionState { IDLE, SCANNING, CONNECTING, CONNECTED, DISCONNECTED }

/** 全局单例仓库：蓝牙服务写入，主界面/悬浮窗订阅，避免模块间直接依赖 */
object BmsRepository {

    private val _data = MutableStateFlow(BmsData())
    val data: StateFlow<BmsData> = _data.asStateFlow()

    private val _connectionState = MutableStateFlow(ConnectionState.IDLE)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _connectedDevice = MutableStateFlow<BmsDevice?>(null)
    val connectedDevice: StateFlow<BmsDevice?> = _connectedDevice.asStateFlow()

    private val _devices = MutableStateFlow<List<BmsDevice>>(emptyList())
    val devices: StateFlow<List<BmsDevice>> = _devices.asStateFlow()

    private val _mockMode = MutableStateFlow(false)
    val mockMode: StateFlow<Boolean> = _mockMode.asStateFlow()

    /** 悬浮窗 -> 服务 的断开指令（SharedFlow，事件型） */
    private val _disconnectRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val disconnectRequests: SharedFlow<Unit> = _disconnectRequests.asSharedFlow()

    fun updateData(d: BmsData) { _data.value = d }
    fun setConnectionState(s: ConnectionState) { _connectionState.value = s }
    fun setConnectedDevice(d: BmsDevice?) { _connectedDevice.value = d }
    fun setDevices(list: List<BmsDevice>) { _devices.value = list }
    fun setMockMode(on: Boolean) { _mockMode.value = on }
    fun isMockMode() = _mockMode.value
    fun requestDisconnect() { _disconnectRequests.tryEmit(Unit) }
}
