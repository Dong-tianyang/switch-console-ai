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

        const val VID_FTDI = 0x0403
        const val PID_FT232R = 0x6001

        private fun createExtendedProber(): UsbSerialProber {
            val customTable = ProbeTable().apply {
                // Priority: FTDI FT232R / FT232RL / FT231X / FT2232 / FT4232 / FT232H
                addProduct(VID_FTDI, PID_FT232R, FtdiSerialDriver::class.java)
                addProduct(VID_FTDI, 0x6010, FtdiSerialDriver::class.java)
                addProduct(VID_FTDI, 0x6011, FtdiSerialDriver::class.java)
                addProduct(VID_FTDI, 0x6014, FtdiSerialDriver::class.java)
                addProduct(VID_FTDI, 0x6015, FtdiSerialDriver::class.java)
                // WCH CH340/CH341/CH9102
                addProduct(0x1A86, 0x7523, Ch34xSerialDriver::class.java)
                addProduct(0x1A86, 0x5523, Ch34xSerialDriver::class.java)
                addProduct(0x1A86, 0x55D4, CdcAcmSerialDriver::class.java)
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
            val customDrivers = createExtendedProber().findAllDrivers(usbManager)
            val defaultDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            val merged = LinkedHashMap<Int, UsbSerialDriver>()
            // Prefer custom prober first so FTDI FT232R always resolves to FtdiSerialDriver
            for (d in customDrivers) merged[d.device.deviceId] = d
            for (d in defaultDrivers) merged.putIfAbsent(d.device.deviceId, d)
            // Sort FTDI FT232R devices to the front for immediate plug-and-play priority
            return merged.values.sortedWith(
                compareByDescending<UsbSerialDriver> { it.device.vendorId == VID_FTDI && it.device.productId == PID_FT232R }
                    .thenByDescending { it is FtdiSerialDriver }
            )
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

        fun identifyChipLabel(vendorId: Int, productId: Int, driverClassName: String = ""): String {
            if (vendorId == VID_FTDI || driverClassName.contains("Ftdi", ignoreCase = true)) {
                return when (productId) {
                    PID_FT232R -> "FTDI FT232R / FT232RL (优先适配)"
                    0x6015 -> "FTDI FT231X"
                    0x6010 -> "FTDI FT2232"
                    0x6011 -> "FTDI FT4232"
                    0x6014 -> "FTDI FT232H"
                    else -> "FTDI USB-Serial"
                }
            }
            return when {
                driverClassName.contains("Ch34", ignoreCase = true) || vendorId == 0x1A86 -> "WCH CH340/CH341"
                driverClassName.contains("Cp21", ignoreCase = true) || vendorId == 0x10C4 -> "Silicon Labs CP2102"
                driverClassName.contains("Prolific", ignoreCase = true) || vendorId == 0x067B -> "Prolific PL2303"
                driverClassName.contains("CdcAcm", ignoreCase = true) -> "USB CDC/ACM"
                else -> "VID:0x${vendorId.toString(16)} PID:0x${productId.toString(16)}"
            }
        }

        private fun identifyChipFamily(driver: UsbSerialDriver, device: UsbDevice): String {
            return identifyChipLabel(device.vendorId, device.productId, driver.javaClass.simpleName)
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
            _state.value = ConnectionState.Connecting("正在扫描 USB Console 线 (优先 FTDI FT232R)...")

            val drivers = findAllDrivers(context)
            if (drivers.isEmpty()) {
                val msg = "未检测到 USB 转串口设备，请确认已将 FT232R/CH340/CP2102 Console 线插入手机并开启 OTG 功能。"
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
                _state.value = ConnectionState.Connecting("等待 USB 权限授权 (${identifyChipFamily(driver, device)})...")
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
            // FTDI FT232R best practice: assert DTR/RTS and purge stale RX/TX hardware FIFOs
            runCatching { port.dtr = true }
            runCatching { port.rts = true }
            runCatching { port.purgeHwBuffers(true, true) }

            serialPort = port
            currentBaudRate = baudRate
            activeLabel = identifyChipFamily(driver, device)
            activeDetail = "${device.productName ?: "FT232R/USB-Serial"} (${baudRate} 8N1)"

            val manager = SerialInputOutputManager(port, this@UsbSerialTransport).apply {
                readBufferSize = 4096
            }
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
                    val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    if (target == null || target.deviceId == device.deviceId) {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        if (!deferred.isCompleted) deferred.complete(granted)
                    }
                }
            }
        }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        // Android 14/15 (Xiaomi 15 HyperOS / AOSP API 34+): systemui delivers USB permission grant broadcast,
        // so RECEIVER_EXPORTED is required for reliable callback delivery across all ROMs.
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
            val pendingIntent = PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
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
            // Chunk long commands at <=48 bytes for 9600-bps switch Console ports (prevents UART FIFO overflow on older ZTE/Huawei)
            val chunkSize = if (currentBaudRate <= 19200) 48 else 256
            var offset = 0
            while (offset < data.size) {
                val end = minOf(offset + chunkSize, data.size)
                val slice = if (offset == 0 && end == data.size) data else data.copyOfRange(offset, end)
                port.write(slice, 2000)
                offset = end
                if (offset < data.size) {
                    Thread.sleep(25)
                }
            }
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
            runCatching { port.dtr = true }
            runCatching { port.rts = true }
            runCatching { port.purgeHwBuffers(true, true) }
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
