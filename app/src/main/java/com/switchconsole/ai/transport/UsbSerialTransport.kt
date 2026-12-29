package com.switchconsole.ai.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.Ch34xSerialDriver
import com.hoho.android.usbserial.driver.Cp21xxSerialDriver
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.ProlificSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.ConnectionType
import com.switchconsole.ai.model.UsbDeviceSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.Executors

/**
 * 免 Root USB 串口通信实现，基于 usb-serial-for-android。
 * 兼容主流芯片：FTDI (FT232RL)、CH340/CH341/CH9102、CP2102/CP210x、PL2303、CDC-ACM。
 */
class UsbSerialTransport(
    private val context: Context,
    private val targetDeviceId: Int? = null
) : ConsoleTransport, SerialInputOutputManager.Listener {

    companion object {
        const val ACTION_USB_PERMISSION = "com.switchconsole.ai.USB_PERMISSION"

        private fun createExtendedProber(): UsbSerialProber {
            val customTable = ProbeTable().apply {
                // Extra WCH CH340/CH341/CH9102 PIDs
                addProduct(0x1A86, 0x7523, Ch34xSerialDriver::class.java)
                addProduct(0x1A86, 0x5523, Ch34xSerialDriver::class.java)
                addProduct(0x1A86, 0x55D4, CdcAcmSerialDriver::class.java)
                // FTDI FT232RL / FT231X / FT2232
                addProduct(0x0403, 0x6001, FtdiSerialDriver::class.java)
                addProduct(0x0403, 0x6010, FtdiSerialDriver::class.java)
                addProduct(0x0403, 0x6011, FtdiSerialDriver::class.java)
                addProduct(0x0403, 0x6014, FtdiSerialDriver::class.java)
                addProduct(0x0403, 0x6015, FtdiSerialDriver::class.java)
                // Silicon Labs CP2102 / CP2104 / CP2105
                addProduct(0x10C4, 0xEA60, Cp21xxSerialDriver::class.java)
                addProduct(0x10C4, 0xEA70, Cp21xxSerialDriver::class.java)
                addProduct(0x10C4, 0xEA71, Cp21xxSerialDriver::class.java)
                // Prolific PL2303 / PL2303HX / PL2303GC
                addProduct(0x067B, 0x2303, ProlificSerialDriver::class.java)
                addProduct(0x067B, 0x23A3, ProlificSerialDriver::class.java)
                addProduct(0x067B, 0x23C3, ProlificSerialDriver::class.java)
                addProduct(0x067B, 0x23D3, ProlificSerialDriver::class.java)
            }
            return UsbSerialProber(customTable)
        }

        fun findAllDrivers(context: Context): List<UsbSerialDriver> {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val defaultDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            val customDrivers = createExtendedProber().findAllDrivers(usbManager)
            val merged = LinkedHashMap<Int, UsbSerialDriver>()
            for (d in defaultDrivers) merged[d.device.deviceId] = d
            for (d in customDrivers) merged.putIfAbsent(d.device.deviceId, d)
            return merged.values.toList()
        }

        fun listDevices(context: Context): List<UsbDeviceSummary> {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            return findAllDrivers(context).map { driver ->
                val dev = driver.device
                UsbDeviceSummary(
                    deviceId = dev.deviceId,
                    deviceName = dev.deviceName,
                    vendorId = dev.vendorId,
                    productId = dev.productId,
                    chipFamily = identifyChipFamily(driver, dev),
                    productName = dev.productName ?: "USB Serial Adapter",
                    hasPermission = usbManager.hasPermission(dev)
                )
            }
        }

        private fun identifyChipFamily(driver: UsbSerialDriver, device: UsbDevice): String {
            return when (driver) {
                is FtdiSerialDriver -> "FTDI (FT232RL)"
                is Ch34xSerialDriver -> "WCH CH340/CH341"
                is Cp21xxSerialDriver -> "Silicon Labs CP2102"
                is ProlificSerialDriver -> "Prolific PL2303"
                is CdcAcmSerialDriver -> "USB CDC/ACM"
                else -> "VID:0x${device.vendorId.toString(16)} PID:0x${device.productId.toString(16)}"
            }
        }
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _incomingBytes = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val incomingBytes: SharedFlow<ByteArray> = _incomingBytes.asSharedFlow()

    private var serialPort: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private var activeLabel: String = "USB Console"
    private var activeDetail: String = ""
    private var currentBaudRate: Int = 9600

    override suspend fun connect(baudRate: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            disconnect()
            _state.value = ConnectionState.Connecting("正在扫描 USB Console 线...")

            val drivers = findAllDrivers(context)
            if (drivers.isEmpty()) {
                val msg = "未检测到 USB 转串口设备，请确认已插入 Type-C Console 线并开启手机 OTG 功能。"
                _state.value = ConnectionState.Error(msg)
                return@withContext Result.failure(IOException(msg))
            }

            val driver = if (targetDeviceId != null) {
                drivers.firstOrNull { it.device.deviceId == targetDeviceId } ?: drivers.first()
            } else {
                drivers.first()
            }

            val device = driver.device
            if (!usbManager.hasPermission(device)) {
                _state.value = ConnectionState.Connecting("等待 USB 权限授权...")
                val granted = requestUsbPermission(device)
                if (!granted) {
                    val msg = "用户未授予 USB 设备访问权限。"
                    _state.value = ConnectionState.Error(msg)
                    return@withContext Result.failure(SecurityException(msg))
                }
            }

            val connection = usbManager.openDevice(device)
                ?: return@withContext Result.failure<Unit>(IOException("无法打开 USB 设备连接")).also {
                    _state.value = ConnectionState.Error("无法打开 USB 设备连接")
                }

            val port = driver.ports.firstOrNull()
                ?: return@withContext Result.failure<Unit>(IOException("USB 设备无可用串口通道")).also {
                    connection.close()
                    _state.value = ConnectionState.Error("USB 设备无可用串口通道")
                }

            port.open(connection)
            port.setParameters(
                baudRate,
                UsbSerialPort.DATABITS_8,
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            )
            runCatching { port.dtr = true }
            runCatching { port.rts = true }

            serialPort = port
            currentBaudRate = baudRate
            activeLabel = identifyChipFamily(driver, device)
            activeDetail = "${device.productName ?: "USB-Serial"} (${baudRate} 8N1)"

            val manager = SerialInputOutputManager(port, this@UsbSerialTransport)
            ioManager = manager
            ioExecutor.submit(manager)

            _state.value = ConnectionState.Connected(
                type = ConnectionType.USB_SERIAL,
                label = activeLabel,
                detail = activeDetail,
                baudRate = baudRate
            )
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = "USB 串口打开失败: ${e.message ?: e.javaClass.simpleName}"
            _state.value = ConnectionState.Error(msg)
            disconnectInternal()
            Result.failure(e)
        }
    }

    private suspend fun requestUsbPermission(device: UsbDevice): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == ACTION_USB_PERMISSION) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    deferred.complete(granted)
                }
            }
        }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        try {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
            val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
            usbManager.requestPermission(device, pendingIntent)
            return withTimeoutOrNull(25_000L) { deferred.await() } ?: false
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        disconnectInternal()
        _state.value = ConnectionState.Disconnected
    }

    private fun disconnectInternal() {
        runCatching { ioManager?.stop() }
        ioManager = null
        runCatching { serialPort?.close() }
        serialPort = null
    }

    override suspend fun write(data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        val port = serialPort
            ?: return@withContext Result.failure(IOException("USB 串口未连接"))
        return@withContext try {
            port.write(data, 2000)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setBaudRate(baudRate: Int): Result<Unit> = withContext(Dispatchers.IO) {
        val port = serialPort
            ?: return@withContext Result.failure(IOException("USB 串口未连接"))
        return@withContext try {
            port.setParameters(
                baudRate,
                UsbSerialPort.DATABITS_8,
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            )
            currentBaudRate = baudRate
            activeDetail = activeDetail.replace(Regex("\\(\\d+ 8N1\\)"), "($baudRate 8N1)")
            _state.value = ConnectionState.Connected(
                type = ConnectionType.USB_SERIAL,
                label = activeLabel,
                detail = activeDetail,
                baudRate = baudRate
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun onNewData(data: ByteArray?) {
        if (data != null && data.isNotEmpty()) {
            _incomingBytes.tryEmit(data.copyOf())
        }
    }

    override fun onRunError(e: Exception?) {
        val msg = "USB 串口断开: ${e?.message ?: "连接异常"}"
        disconnectInternal()
        _state.value = ConnectionState.Error(msg)
    }
}
