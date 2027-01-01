package com.switchconsole.ai.serial

import com.switchconsole.ai.model.AuditCategory
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.PromptMode
import com.switchconsole.ai.model.SwitchVendor
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.TerminalLineType
import com.switchconsole.ai.storage.AuditLogRepository
import com.switchconsole.ai.transport.ConsoleTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import java.io.ByteArrayOutputStream

data class CommandResponse(
    val command: String,
    val output: String,
    val detectedPrompt: DetectedPrompt?,
    val cliError: String?,
    val timedOut: Boolean
)

/**
 * 串口会话状态机：
 * - 管理底层 Transport（USB / 蓝牙 SPP / 模拟交换机）
 * - 自动初始化：唤醒提示符、可选波特率自动探测 (9600/115200)、自动关闭分页、采集版本指纹
 * - 同步命令执行器（带 --More-- 自动翻页、报错捕获、互斥防交错）
 * - 支持任意时刻用户手动敲命令或发 Ctrl+C 接管
 */
class ConsoleSessionManager(
    private val auditLogger: AuditLogRepository? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commandMutex = Mutex()
    private val lineIdGen = AtomicLong(1L)

    private var activeTransport: ConsoleTransport? = null
    private var stateCollectJob: Job? = null
    private var rxCollectJob: Job? = null

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _deviceContext = MutableStateFlow(DeviceContext())
    val deviceContext: StateFlow<DeviceContext> = _deviceContext.asStateFlow()

    private val _terminalLines = MutableStateFlow<List<TerminalLine>>(emptyList())
    val terminalLines: StateFlow<List<TerminalLine>> = _terminalLines.asStateFlow()

    private val _isInitializing = MutableStateFlow(false)
    val isInitializing: StateFlow<Boolean> = _isInitializing.asStateFlow()

    // Active command capture buffer (guarded via synchronized lock)
    private val captureLock = Any()
    private val captureBuffer = StringBuilder()
    private var captureRawBytes = mutableListOf<Byte>()
    private var lastRxTimestampMs: Long = 0L
    private var backupBytes: ByteArrayOutputStream? = null
    private var backupOverflow = false

    // Rolling line builder for terminal display
    private val partialLine = StringBuilder()

    suspend fun connect(
        transport: ConsoleTransport,
        baudRate: Int = 9600,
        autoProbeBaud: Boolean = true
    ): Result<Unit> {
        disconnect()
        activeTransport = transport

        stateCollectJob = scope.launch {
            transport.state.collect { st ->
                _connectionState.value = st
            }
        }
        rxCollectJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            transport.incomingBytes.collect { bytes ->
                handleIncomingBytes(bytes)
            }
        }

        appendSystemLine("正在建立连接 (${baudRate} 8N1)...")
        val res = transport.connect(baudRate)
        if (res.isFailure) {
            appendLine("连接失败: ${res.exceptionOrNull()?.message}", TerminalLineType.ERROR)
            return res
        }

        auditLogger?.log(
            deviceName = "Console",
            vendor = SwitchVendor.UNKNOWN.displayName,
            category = AuditCategory.SYSTEM,
            summary = "已连接串口 (${baudRate} 8N1)"
        )
        // Run automatic post-connect initialization (detect prompt, disable paging, collect version)
        autoInitialize(initialBaud = baudRate, autoProbeBaud = autoProbeBaud)
        return Result.success(Unit)
    }

    suspend fun disconnect() {
        rxCollectJob?.cancel()
        rxCollectJob = null
        stateCollectJob?.cancel()
        stateCollectJob = null
        activeTransport?.disconnect()
        activeTransport = null
        _connectionState.value = ConnectionState.Disconnected
        _deviceContext.value = DeviceContext()
        appendSystemLine("串口已断开。")
    }

    suspend fun switchBaudRate(baudRate: Int): Result<Unit> {
        val transport = activeTransport ?: return Result.failure(IllegalStateException("未连接串口"))
        val res = transport.setBaudRate(baudRate)
        if (res.isSuccess) {
            _deviceContext.update { it.copy(detectedBaudRate = baudRate) }
            appendSystemLine("波特率已切换为 $baudRate 8N1")
            auditLogger?.log(
                deviceName = _deviceContext.value.hostname.ifBlank { "Console" },
                vendor = _deviceContext.value.vendor.displayName,
                category = AuditCategory.SYSTEM,
                summary = "切换波特率至 $baudRate"
            )
        } else {
            appendLine("切换波特率失败: ${res.exceptionOrNull()?.message}", TerminalLineType.ERROR)
        }
        return res
    }

    /**
     * 连接后自动初始化：
     * 1. 发送回车探测提示符（若无响应或乱码且开启自动试探，尝试 115200 / 9600）
     * 2. 检测登录/提权状态
     * 3. 自动关闭分页（screen-length 0 temporary / terminal length 0）
     * 4. 自动执行 display version / show version 提取设备品牌、型号和系统版本
     */
    suspend fun autoInitialize(initialBaud: Int = _deviceContext.value.detectedBaudRate, autoProbeBaud: Boolean = true) {
        if (activeTransport == null) return
        _isInitializing.value = true
        try {
            appendSystemLine("正在自动探测设备提示符与品牌指纹...")
            var activeBaud = initialBaud
            var probeResp = executeCommandInternal("", timeoutMs = 1500L, autoHandlePager = false, echoToTerminal = false)
            var garbled = synchronized(captureLock) {
                PromptDetector.looksGarbled(captureRawBytes.toByteArray())
            }

            if ((probeResp.detectedPrompt == null || garbled) && autoProbeBaud) {
                val altBaud = if (activeBaud == 9600) 115200 else 9600
                appendSystemLine("当前波特率 $activeBaud 未识别到标准提示符，自动试探 $altBaud...")
                activeTransport?.setBaudRate(altBaud)
                delay(150)
                val altResp = executeCommandInternal("", timeoutMs = 1500L, autoHandlePager = false, echoToTerminal = false)
                if (altResp.detectedPrompt != null) {
                    activeBaud = altBaud
                    probeResp = altResp
                    appendSystemLine("自动探测成功！设备波特率为 $altBaud。")
                } else {
                    // Revert to original baud
                    activeTransport?.setBaudRate(activeBaud)
                }
            }

            val prompt = probeResp.detectedPrompt
            if (prompt == null) {
                appendLine("暂未检测到命令行提示符，请确认 Console 线连接正常或按回车手动唤醒。", TerminalLineType.WARNING)
                _deviceContext.update { it.copy(detectedBaudRate = activeBaud) }
                return
            }

            if (prompt.mode == PromptMode.MORE_PAGER) {
                // Exit stuck ---- More ---- pager safely without dumping hundreds of lines
                activeTransport?.write("q".toByteArray(Charsets.US_ASCII))
                delay(200)
                probeResp = executeCommandInternal("", timeoutMs = 1500L, autoHandlePager = false, echoToTerminal = false)
            }

            val activePrompt = probeResp.detectedPrompt ?: prompt

            if (!PromptDetector.isCommandReadyPrompt(activePrompt)) {
                _deviceContext.update {
                    it.copy(
                        promptMode = activePrompt.mode,
                        rawPrompt = activePrompt.rawPrompt,
                        detectedBaudRate = activeBaud
                    )
                }
                appendLine("设备处于登录状态 (${activePrompt.rawPrompt})，请在「串口终端」手动输入账号/密码后点击重新探测。", TerminalLineType.WARNING)
                return
            }

            val guessedVendor = VendorAdapter.guessVendorFromPrompt(activePrompt.rawPrompt)
            // Immediately reflect guessed vendor & hostname so UI never shows "未识别设备 (HUAWEI)"
            if (guessedVendor != SwitchVendor.UNKNOWN) {
                _deviceContext.update {
                    it.copy(
                        vendor = guessedVendor,
                        hostname = activePrompt.hostname.ifBlank { it.hostname },
                        promptMode = activePrompt.mode,
                        rawPrompt = activePrompt.rawPrompt,
                        detectedBaudRate = activeBaud
                    )
                }
            }

            var pagingDisabled = false

            // Step 2: Disable pagination (Huawei/H3C screen-length 0 temporary works in user-view; still try safely)
            if (activePrompt.mode != PromptMode.CONFIG || (guessedVendor != SwitchVendor.HUAWEI && guessedVendor != SwitchVendor.H3C)) {
                for (pagingCmd in VendorAdapter.pagingDisableCommands(guessedVendor)) {
                    val r = executeCommandInternal(pagingCmd, timeoutMs = 2000L, autoHandlePager = false, echoToTerminal = true)
                    if (r.cliError == null) {
                        pagingDisabled = true
                        break
                    }
                }
            }

            // Step 3: Collect version info (works in both user-view and system-view on Huawei/H3C)
            var versionOutput = ""
            var latestPrompt = activePrompt
            for (verCmd in VendorAdapter.versionCommands(guessedVendor)) {
                val r = executeCommandInternal(verCmd, timeoutMs = 5000L, autoHandlePager = true, echoToTerminal = true)
                latestPrompt = r.detectedPrompt ?: latestPrompt
                if (r.cliError == null && r.output.length > 30) {
                    versionOutput = r.output
                    break
                }
            }

            val ctx = VendorAdapter.fingerprint(
                versionOutput = versionOutput,
                detectedPrompt = latestPrompt,
                baudRate = activeBaud,
                pagingDisabled = pagingDisabled
            )
            _deviceContext.value = ctx
            appendLine(
                "设备识别完成：${ctx.summaryLabel} | 系统 ${ctx.osVersion} | 分页${if (pagingDisabled) "已关闭" else "自动翻页兜底"}",
                TerminalLineType.AI
            )
            auditLogger?.log(
                deviceName = ctx.hostname.ifBlank { ctx.model },
                vendor = ctx.vendor.displayName,
                category = AuditCategory.SYSTEM,
                summary = "设备指纹识别: ${ctx.summaryLabel}",
                detail = versionOutput.take(800)
            )
        } finally {
            _isInitializing.value = false
        }
    }

    /**
     * 同步下发单条命令并等待完整回显（供 AI 侦察与确认执行使用）。
     */
    suspend fun executeCommand(
        command: String,
        timeoutMs: Long = 5000L,
        autoHandlePager: Boolean = true
    ): CommandResponse {
        return executeCommandInternal(command, timeoutMs, autoHandlePager, echoToTerminal = true)
    }

    suspend fun readRunningConfiguration(command: String, displayInTerminal: Boolean): CommandResponse =
        commandMutex.withLock {
            if (!displayInTerminal) synchronized(captureLock) {
                backupBytes = ByteArrayOutputStream()
                backupOverflow = false
            }
            try {
                captureCommand(
                    command, timeoutMs = 120_000L, autoHandlePager = true,
                    echoToTerminal = displayInTerminal, auditOutput = false, maxPagerPages = 200
                )
            } finally {
                if (!displayInTerminal) synchronized(captureLock) {
                    backupBytes = null
                    captureBuffer.clear()
                    captureRawBytes.clear()
                }
            }
        }

    private suspend fun executeCommandInternal(
        command: String,
        timeoutMs: Long,
        autoHandlePager: Boolean,
        echoToTerminal: Boolean
    ): CommandResponse = commandMutex.withLock {
        captureCommand(command, timeoutMs, autoHandlePager, echoToTerminal)
    }

    private suspend fun captureCommand(
        command: String,
        timeoutMs: Long,
        autoHandlePager: Boolean,
        echoToTerminal: Boolean,
        auditOutput: Boolean = true,
        maxPagerPages: Int = 25
    ): CommandResponse {
        val transport = activeTransport ?: return CommandResponse(
            command = command,
            output = "",
            detectedPrompt = null,
            cliError = "串口未连接",
            timedOut = false
        )

        val mode = _deviceContext.value.promptMode
        val confirming = command.equals("y", true) && mode == PromptMode.CONFIRM_PROMPT
        if (command.isNotEmpty() && !confirming && !PromptDetector.isCommandReadyPrompt(mode)) {
            return CommandResponse(command, "", null, "串口处于${mode.label}，已暂停发送", false)
        }
        synchronized(captureLock) {
            captureBuffer.clear()
            captureRawBytes.clear()
            lastRxTimestampMs = System.currentTimeMillis()
        }

        if (echoToTerminal && command.isNotEmpty()) {
            appendLine("> $command", TerminalLineType.TX)
        }

        val payload = if (command.endsWith("?")) {
            command.toByteArray(Charsets.UTF_8)
        } else {
            "$command\r\n".toByteArray(Charsets.UTF_8)
        }

        val writeRes = transport.write(payload)
        if (writeRes.isFailure) {
            return CommandResponse(
                command = command,
                output = "",
                detectedPrompt = null,
                cliError = "串口发送失败: ${writeRes.exceptionOrNull()?.message}",
                timedOut = false
            )
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        var detected: DetectedPrompt? = null
        var timedOut = true
        var pagerSentCount = 0
        var lastPagerEnd = -1

        while (System.currentTimeMillis() < deadline) {
            delay(60)
            // Prompt detection only needs the tail. Preserve full output for the final response.
            val (snapshot, length, idleMs) = synchronized(captureLock) {
                Triple(captureBuffer.substring((captureBuffer.length - 512).coerceAtLeast(0)),
                    captureBuffer.length, System.currentTimeMillis() - lastRxTimestampMs)
            }
            if (synchronized(captureLock) { backupBytes != null && backupOverflow }) break
            val d = PromptDetector.detect(snapshot)

            if (autoHandlePager && d?.mode == PromptMode.MORE_PAGER && length != lastPagerEnd && pagerSentCount < maxPagerPages) {
                lastPagerEnd = length
                pagerSentCount++
                transport.write(" ".toByteArray(Charsets.US_ASCII))
                delay(120)
                continue
            }

            if (d != null && d.mode != PromptMode.MORE_PAGER && idleMs >= 100L) {
                detected = d
                timedOut = false
                break
            }
            if (command.isEmpty() && snapshot.isNotEmpty() && idleMs >= 350L) {
                detected = d
                timedOut = false
                break
            }
        }

        // If '?' help was sent, send Ctrl+C to clear partial line on physical switches
        if (command.endsWith("?")) {
            runCatching { transport.write(byteArrayOf(0x03)) }
            delay(80)
        }

        val rawOutput = synchronized(captureLock) {
            backupBytes?.toString(Charsets.UTF_8.name()) ?: captureBuffer.toString()
        }
        val cleaned = AnsiStripper.stripMoreArtifacts(AnsiStripper.clean(rawOutput)).trim()
        if (command.endsWith("?") && timedOut) {
            detected = PromptDetector.detect(cleaned)
            timedOut = !PromptDetector.isCommandReadyPrompt(detected)
        }
        val cliError = PromptDetector.detectCliError(cleaned)
        if (timedOut) _deviceContext.update { it.copy(promptMode = PromptMode.UNKNOWN, rawPrompt = "") }

        detected?.let { prompt ->
            _deviceContext.update {
                val inferredVendor = if (it.vendor == SwitchVendor.UNKNOWN) {
                    VendorAdapter.guessVendorFromPrompt(prompt.rawPrompt)
                } else {
                    it.vendor
                }
                it.copy(
                    vendor = inferredVendor,
                    promptMode = prompt.mode,
                    rawPrompt = prompt.rawPrompt,
                    hostname = prompt.hostname.ifBlank { it.hostname }
                )
            }
        }

        if (command.isNotEmpty()) {
            auditLogger?.log(
                deviceName = _deviceContext.value.hostname.ifBlank { _deviceContext.value.model },
                vendor = _deviceContext.value.vendor.displayName,
                category = AuditCategory.SERIAL_IO,
                summary = "CLI: $command" + if (cliError != null) " [报错]" else "",
                detail = if (auditOutput) ConsoleOutput.mask(cleaned).take(1500) else ""
            )
        }

        return CommandResponse(
            command = command,
            output = cleaned,
            detectedPrompt = detected,
            cliError = cliError,
            timedOut = timedOut
        )
    }

    /**
     * 手动终端输入：用户随时可直接接管，不等待 AI 流程。
     */
    suspend fun sendManualLine(line: String) {
        val transport = activeTransport ?: run {
            appendLine("串口未连接，无法发送命令。", TerminalLineType.WARNING)
            return
        }
        val secret = _deviceContext.value.promptMode == PromptMode.PASSWORD
        val display = if (secret || line.contains("password ", true)) "••••••" else line
        appendLine("> $display", TerminalLineType.TX)
        val payload = if (!secret && line.endsWith("?")) line else "$line\r\n"
        val res = transport.write(payload.toByteArray(Charsets.UTF_8))
        if (res.isFailure) {
            appendLine("发送失败: ${res.exceptionOrNull()?.message}", TerminalLineType.ERROR)
        } else {
            auditLogger?.log(
                deviceName = _deviceContext.value.hostname.ifBlank { "Console" },
                vendor = _deviceContext.value.vendor.displayName,
                category = AuditCategory.SERIAL_IO,
                summary = "手动命令: $display"
            )
        }
    }

    suspend fun sendRawControl(bytes: ByteArray, label: String) {
        val transport = activeTransport ?: return
        appendSystemLine("发送控制键: $label")
        transport.write(bytes)
    }

    fun clearTerminal() {
        _terminalLines.value = emptyList()
    }

    fun appendSystemLine(text: String) = appendLine(text, TerminalLineType.SYSTEM)

    fun appendLine(text: String, type: TerminalLineType) {
        _terminalLines.update { current ->
            val updated = current + TerminalLine(
                id = lineIdGen.getAndIncrement(),
                text = text,
                type = type
            )
            if (updated.size > 2000) updated.takeLast(2000) else updated
        }
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val text = String(bytes, Charsets.UTF_8)
        synchronized(captureLock) {
            captureBuffer.append(text)
            if (captureRawBytes.size < 4096) {
                for (b in bytes) captureRawBytes.add(b)
            }
            lastRxTimestampMs = System.currentTimeMillis()
            backupBytes?.let {
                if (it.size() + bytes.size > 8 * 1024 * 1024) backupOverflow = true
                if (!backupOverflow) it.write(bytes)
                return
            }
        }

        val cleaned = AnsiStripper.clean(text)
        val newLines = mutableListOf<String>()
        for (ch in cleaned) {
            if (ch == '\n') {
                newLines.add(partialLine.toString())
                partialLine.clear()
            } else {
                partialLine.append(ch)
            }
        }
        // Flush prompt-like tail immediately so interactive prompt is visible without trailing \n
        val tail = partialLine.toString()
        val tailPrompt = PromptDetector.detect(tail)
        val detectedTail = tailPrompt ?: PromptDetector.detect(newLines.lastOrNull { it.isNotBlank() }.orEmpty())
        if (detectedTail != null) {
            if (tailPrompt != null) {
                newLines.add(tail)
                partialLine.clear()
            }
            _deviceContext.update {
                val inferredVendor = if (it.vendor == SwitchVendor.UNKNOWN) {
                    VendorAdapter.guessVendorFromPrompt(detectedTail.rawPrompt)
                } else {
                    it.vendor
                }
                it.copy(
                    vendor = inferredVendor,
                    promptMode = detectedTail.mode,
                    rawPrompt = detectedTail.rawPrompt,
                    hostname = detectedTail.hostname.ifBlank { it.hostname }
                )
            }
        }

        if (newLines.isNotEmpty()) {
            _terminalLines.update { current ->
                val added = newLines.map { line ->
                    val type = if (PromptDetector.detectCliError(line) != null) {
                        TerminalLineType.ERROR
                    } else {
                        TerminalLineType.RX
                    }
                    TerminalLine(id = lineIdGen.getAndIncrement(), text = line, type = type)
                }
                val combined = current + added
                if (combined.size > 2000) combined.takeLast(2000) else combined
            }
        }
    }
}
