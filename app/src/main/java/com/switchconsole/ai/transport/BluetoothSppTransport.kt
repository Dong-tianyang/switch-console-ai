package com.switchconsole.ai.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.switchconsole.ai.model.BluetoothDeviceSummary
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.ConnectionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * 蓝牙串口（SPP / RFCOMM）扩展传输层，用于无线蓝牙 Console 适配器。
 */
class BluetoothSppTransport(
    private val context: Context,
    private val deviceAddress: String
) : ConsoleTransport {

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        fun hasBluetoothPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        @SuppressLint("MissingPermission")
        fun listPairedDevices(context: Context): List<BluetoothDeviceSummary> {
            if (!hasBluetoothPermission(context)) return emptyList()
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter = manager?.adapter ?: return emptyList()
            if (!adapter.isEnabled) return emptyList()
            return adapter.bondedDevices.orEmpty().map { dev ->
                BluetoothDeviceSummary(
                    name = dev.name ?: dev.address,
                    address = dev.address
                )
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _incomingBytes = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val incomingBytes: SharedFlow<ByteArray> = _incomingBytes.asSharedFlow()

    private var socket: BluetoothSocket? = null
    private var readJob: Job? = null

    @SuppressLint("MissingPermission")
    override suspend fun connect(baudRate: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (!hasBluetoothPermission(context)) {
            val msg = "缺少蓝牙连接权限 (BLUETOOTH_CONNECT)"
            _state.value = ConnectionState.Error(msg)
            return@withContext Result.failure(SecurityException(msg))
        }
        try {
            disconnect()
            _state.value = ConnectionState.Connecting("正在连接蓝牙串口 $deviceAddress...")
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = manager?.adapter
                ?: throw IOException("设备不支持蓝牙")
            if (!adapter.isEnabled) throw IOException("请先开启手机蓝牙")

            val device = adapter.getRemoteDevice(deviceAddress)
            val sock = device.createRfcommSocketToServiceRecord(SPP_UUID)
            sock.connect()
            socket = sock

            _state.value = ConnectionState.Connected(
                type = ConnectionType.BLUETOOTH_SPP,
                label = "蓝牙 SPP (${device.name ?: deviceAddress})",
                detail = deviceAddress,
                baudRate = baudRate
            )

            readJob = scope.launch {
                val buffer = ByteArray(1024)
                val input = sock.inputStream
                try {
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            _incomingBytes.tryEmit(buffer.copyOf(read))
                        }
                    }
                } catch (e: Exception) {
                    if (isActive) {
                        _state.value = ConnectionState.Error("蓝牙串口断开: ${e.message}")
                    }
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            disconnectInternal()
            val msg = "蓝牙 SPP 连接失败: ${e.message}"
            _state.value = ConnectionState.Error(msg)
            Result.failure(e)
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        disconnectInternal()
        _state.value = ConnectionState.Disconnected
    }

    private fun disconnectInternal() {
        readJob?.cancel()
        readJob = null
        runCatching { socket?.close() }
        socket = null
    }

    override suspend fun write(data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        val sock = socket ?: return@withContext Result.failure(IOException("蓝牙串口未连接"))
        return@withContext try {
            sock.outputStream.write(data)
            sock.outputStream.flush()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setBaudRate(baudRate: Int): Result<Unit> {
        // 蓝牙 SPP 波特率由适配器端控制，此处仅更新展示状态
        val cur = _state.value
        if (cur is ConnectionState.Connected) {
            _state.value = cur.copy(baudRate = baudRate)
        }
        return Result.success(Unit)
    }
}
