package io.github.seewoassistant.auraunlock.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.seewoassistant.auraunlock.data.AppPrefs
import io.github.seewoassistant.auraunlock.net.BridgeApi
import io.github.seewoassistant.auraunlock.net.BridgeDiscovery
import io.github.seewoassistant.auraunlock.net.DiscoveredBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

data class HistoryItem(
    val id: Long,
    val time: Long,
    val success: Boolean,
    val message: String,
)

data class UiState(
    val host: String = "",
    val port: String = AppPrefs.DEFAULT_PORT.toString(),
    val token: String = "",
    val showToken: Boolean = false,
    val online: Boolean? = null,
    val locked: Boolean? = null,
    val controllerReady: Boolean? = null,
    val authEnabled: Boolean? = null,
    val bridgeVersion: String? = null,
    val deviceName: String? = null,
    val connecting: Boolean = false,
    val unlocking: Boolean = false,
    val scanning: Boolean = false,
    val discoveries: List<DiscoveredBridge> = emptyList(),
    val history: List<HistoryItem> = emptyList(),
    val notice: String? = null,
    val error: String? = null,
)

class UnlockViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = AppPrefs(app)

    private val _state = MutableStateFlow(
        UiState(
            host = prefs.host,
            port = prefs.port.toString(),
            token = prefs.token,
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        // token 现在可留空（桥 auth:false），有 host 就尝试自动连接。
        if (_state.value.host.isNotBlank()) {
            testConnection()
        }
    }

    fun updateHost(value: String) {
        _state.update { it.copy(host = value.trimStart()) }
    }

    fun updatePort(value: String) {
        val digits = value.filter { it.isDigit() }.take(5)
        _state.update { it.copy(port = digits) }
    }

    fun updateToken(value: String) {
        _state.update { it.copy(token = value.trim()) }
    }

    fun toggleTokenVisible() {
        _state.update { it.copy(showToken = !it.showToken) }
    }

    fun saveAndTest() {
        val s = _state.value
        if (s.host.isBlank()) {
            _state.update { it.copy(error = "请填写电脑 IP 或主机名") }
            return
        }
        val port = s.port.toIntOrNull()
        if (port == null || port !in 1..65535) {
            _state.update { it.copy(error = "端口必须是 1-65535") }
            return
        }

        prefs.host = s.host.trim()
        prefs.port = port
        prefs.token = s.token.trim()
        testConnection(showSuccessNotice = true)
    }

    fun testConnection(showSuccessNotice: Boolean = false) {
        val s = _state.value
        val port = s.port.toIntOrNull() ?: return
        if (s.host.isBlank() || port !in 1..65535) return
        if (s.connecting) return

        viewModelScope.launch {
            _state.update { it.copy(connecting = true, error = null) }
            try {
                val status = BridgeApi(s.host.trim(), port, s.token.trim()).status()
                if (status.ok) {
                    _state.update {
                        it.copy(
                            connecting = false,
                            online = true,
                            locked = status.locked,
                            controllerReady = status.controllerReady,
                            authEnabled = status.auth,
                            bridgeVersion = status.version,
                            deviceName = status.deviceName,
                            notice = if (showSuccessNotice) "连接成功" else null,
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            connecting = false,
                            online = false,
                            error = mapError(status.error, status.message, status.httpCode),
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(connecting = false, online = false, error = networkError(e))
                }
            }
        }
    }

    fun unlock() {
        val s = _state.value
        val port = s.port.toIntOrNull() ?: return
        if (s.host.isBlank() || port !in 1..65535) {
            _state.update { it.copy(error = "请先填写连接信息并测试连接") }
            return
        }
        if (s.unlocking) return

        viewModelScope.launch {
            _state.update { it.copy(unlocking = true, error = null) }
            try {
                val result = BridgeApi(s.host.trim(), port, s.token.trim()).unlock()
                if (result.ok) {
                    addHistory(true, if (result.locked) "解锁指令已发送" else "已解锁")
                    _state.update {
                        it.copy(
                            unlocking = false,
                            online = true,
                            locked = result.locked,
                            notice = if (result.locked) "解锁指令已发送" else "已解锁",
                        )
                    }
                    delay(600)
                    refreshQuietly()
                } else {
                    val message = mapError(result.error, result.message, result.httpCode)
                    addHistory(false, message)
                    _state.update {
                        it.copy(
                            unlocking = false,
                            error = message,
                            locked = if (result.error == "not_locked") false else it.locked,
                        )
                    }
                }
            } catch (e: Exception) {
                val message = networkError(e)
                addHistory(false, message)
                _state.update { it.copy(unlocking = false, error = message) }
            }
        }
    }

    fun scanLan() {
        if (_state.value.scanning) return
        viewModelScope.launch {
            _state.update { it.copy(scanning = true, discoveries = emptyList(), error = null) }
            val found = runCatching { BridgeDiscovery.discover() }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    scanning = false,
                    discoveries = found,
                    notice = when {
                        found.isEmpty() -> "未发现设备，请检查防火墙或手动输入 IP"
                        else -> "发现 ${found.size} 台桥设备"
                    },
                )
            }
        }
    }

    fun useDiscovery(device: DiscoveredBridge) {
        prefs.host = device.host
        prefs.port = device.port
        _state.update {
            it.copy(
                host = device.host,
                port = device.port.toString(),
                discoveries = emptyList(),
                notice = "已选择 ${device.name}",
            )
        }
        testConnection()
    }

    fun dismissDiscoveries() {
        _state.update { it.copy(discoveries = emptyList()) }
    }

    fun consumeMessages() {
        _state.update { it.copy(notice = null, error = null) }
    }

    fun clearHistory() {
        _state.update { it.copy(history = emptyList()) }
    }

    private suspend fun refreshQuietly() {
        val s = _state.value
        val port = s.port.toIntOrNull() ?: return
        runCatching {
            val status = BridgeApi(s.host.trim(), port, s.token.trim()).status()
            if (status.ok) {
                _state.update {
                    it.copy(
                        online = true,
                        locked = status.locked,
                        controllerReady = status.controllerReady,
                        authEnabled = status.auth,
                        bridgeVersion = status.version,
                        deviceName = status.deviceName,
                    )
                }
            }
        }
    }

    private fun addHistory(success: Boolean, message: String) {
        val item = HistoryItem(
            id = System.nanoTime(),
            time = System.currentTimeMillis(),
            success = success,
            message = message,
        )
        _state.update { it.copy(history = (listOf(item) + it.history).take(8)) }
    }

    private fun mapError(error: String?, message: String?, httpCode: Int): String = when (error) {
        "unauthorized" -> "令牌错误，请检查 lanBridge.json 中的 token"
        "controller_not_ready" -> message ?: "桥已连接，但未找到锁屏控制器"
        "not_locked" -> "当前没有检测到锁屏"
        "rate_limited" -> "鉴权失败次数过多，请稍后再试"
        "too_frequent" -> "操作过于频繁，请稍后再试"
        "lan_only" -> "桥只允许局域网访问，请检查手机网络"
        null -> message ?: "请求失败（HTTP $httpCode）"
        else -> message ?: error
    }

    private fun networkError(e: Exception): String = when (e) {
        is SocketTimeoutException -> "连接超时，请检查 IP、端口和防火墙"
        is ConnectException -> "无法连接，请确认桥已启动且在同一局域网"
        is UnknownHostException -> "找不到主机，请检查 IP 或主机名"
        else -> "网络错误：${e.message ?: e.javaClass.simpleName}"
    }
}
