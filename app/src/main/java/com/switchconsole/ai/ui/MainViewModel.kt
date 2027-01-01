package com.switchconsole.ai.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.switchconsole.ai.ai.AiOrchestrator
import com.switchconsole.ai.ai.OpenAiClient
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.BluetoothDeviceSummary
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ChatMessage
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.MockSwitchProfile
import com.switchconsole.ai.model.PortSnapshot
import com.switchconsole.ai.model.PromptMode
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.UsbDeviceSummary
import com.switchconsole.ai.model.VoiceRecordingState
import com.switchconsole.ai.serial.ConsoleSessionManager
import com.switchconsole.ai.serial.ConsoleOutput
import com.switchconsole.ai.serial.PortSurvey
import com.switchconsole.ai.serial.PromptDetector
import com.switchconsole.ai.serial.VendorAdapter
import com.switchconsole.ai.serial.portDetailCommand
import com.switchconsole.ai.serial.surveyCommands
import kotlinx.coroutines.flow.drop
import com.switchconsole.ai.storage.AuditLogRepository
import com.switchconsole.ai.storage.SettingsRepository
import com.switchconsole.ai.storage.SnapshotRepository
import com.switchconsole.ai.transport.BluetoothSppTransport
import com.switchconsole.ai.transport.MockSwitchTransport
import com.switchconsole.ai.transport.UsbSerialTransport
import com.switchconsole.ai.util.DeviceCompatHelper
import com.switchconsole.ai.voice.OfflineSpeech
import com.switchconsole.ai.voice.VoiceController
import com.switchconsole.ai.voice.WeChatAudioRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    val settingsRepo = SettingsRepository(appContext)
    val snapshotRepo = SnapshotRepository(appContext)
    val auditRepo = AuditLogRepository(appContext)

    private val llmClient = OpenAiClient()
    val sessionManager = ConsoleSessionManager(auditRepo)
    val aiOrchestrator = AiOrchestrator(sessionManager, llmClient, snapshotRepo, auditRepo)
    private val voiceController = VoiceController(appContext)
    private val audioRecorder = WeChatAudioRecorder()

    val connectionState: StateFlow<ConnectionState> = sessionManager.connectionState
    val deviceContext: StateFlow<DeviceContext> = sessionManager.deviceContext
    val terminalLines: StateFlow<List<TerminalLine>> = sessionManager.terminalLines
    val isInitializing: StateFlow<Boolean> = sessionManager.isInitializing
    val workflowPhase: StateFlow<AiWorkflowPhase> = aiOrchestrator.phase
    val chatMessages: StateFlow<List<ChatMessage>> = aiOrchestrator.chatMessages
    val llmConfig: StateFlow<LlmConfig> = settingsRepo.config
    val snapshots = snapshotRepo.snapshots
    val auditEntries = auditRepo.entries

    private val _voiceRecording = MutableStateFlow(VoiceRecordingState())
    val voiceRecording: StateFlow<VoiceRecordingState> = _voiceRecording.asStateFlow()

    private val _usbDevices = MutableStateFlow<List<UsbDeviceSummary>>(emptyList())
    val usbDevices: StateFlow<List<UsbDeviceSummary>> = _usbDevices.asStateFlow()

    private val _btDevices = MutableStateFlow<List<BluetoothDeviceSummary>>(emptyList())
    val btDevices: StateFlow<List<BluetoothDeviceSummary>> = _btDevices.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _llmTestStatus = MutableStateFlow<String?>(null)
    val llmTestStatus: StateFlow<String?> = _llmTestStatus.asStateFlow()

    private val _portSurvey = MutableStateFlow(PortSurvey())
    val portSurvey = _portSurvey.asStateFlow()
    private var surveyJob: Job? = null
    private var assistantJob: Job? = null

    private val _configExportName = MutableStateFlow<String?>(null)
    val configExportName = _configExportName.asStateFlow()
    private var pendingConfig: String? = null
    private val _consoleShortcutBusy = MutableStateFlow(false)
    val consoleShortcutBusy = _consoleShortcutBusy.asStateFlow()

    private var recordingLimit: Job? = null

    init {
        voiceController.ttsEnabled = llmConfig.value.ttsEnabled
        refreshDevices()
        viewModelScope.launch {
            connectionState.drop(1).collect {
                if (it !is ConnectionState.Connected) {
                    surveyJob?.cancel()
                    _portSurvey.value = PortSurvey()
                }
            }
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun refreshDevices() {
        _usbDevices.value = runCatching { UsbSerialTransport.listDevices(appContext) }.getOrDefault(emptyList())
        _btDevices.value = runCatching { BluetoothSppTransport.listPairedDevices(appContext) }.getOrDefault(emptyList())
    }

    private suspend fun resetConsoleActions() {
        surveyJob?.cancelAndJoin()
        assistantJob?.cancelAndJoin()
        aiOrchestrator.startNewConversation()
        _portSurvey.value = PortSurvey()
    }

    private fun launchAssistant(action: suspend () -> Unit) {
        if (assistantJob?.isActive == true || surveyJob?.isActive == true || isInitializing.value) {
            showToast("请等当前操作完成")
            return
        }
        assistantJob = viewModelScope.launch { action() }
    }

    fun connectUsb(deviceId: Int? = null, baudRate: Int = llmConfig.value.defaultBaudRate) {
        viewModelScope.launch {
            resetConsoleActions()
            val transport = UsbSerialTransport(appContext, deviceId)
            val res = sessionManager.connect(
                transport = transport,
                baudRate = baudRate,
                autoProbeBaud = llmConfig.value.autoProbeBaudRate
            )
            if (res.isSuccess) {
                showToast("✅ USB 串口连接成功 (${baudRate} 8N1)")
            } else {
                showToast("❌ USB 连接失败：${res.exceptionOrNull()?.message ?: "未检测到串口线"}")
            }
        }
    }

    fun connectBluetooth(address: String) {
        viewModelScope.launch {
            resetConsoleActions()
            val transport = BluetoothSppTransport(appContext, address)
            val res = sessionManager.connect(
                transport = transport,
                baudRate = llmConfig.value.defaultBaudRate,
                autoProbeBaud = false
            )
            if (res.isSuccess) {
                showToast("✅ 蓝牙串口连接成功")
            } else {
                showToast("❌ 蓝牙连接失败：${res.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }
    }

    fun connectMockSwitch(profile: MockSwitchProfile) {
        viewModelScope.launch {
            resetConsoleActions()
            val transport = MockSwitchTransport(profile)
            sessionManager.connect(
                transport = transport,
                baudRate = llmConfig.value.defaultBaudRate,
                autoProbeBaud = false
            )
            showToast("✅ 连接成功：${profile.displayName}")
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            resetConsoleActions()
            sessionManager.disconnect()
        }
    }

    private fun canReadDevice(): Boolean {
        val phase = workflowPhase.value
        return connectionState.value is ConnectionState.Connected &&
            !isInitializing.value && phase !is AiWorkflowPhase.Executing &&
            phase !is AiWorkflowPhase.Verifying && phase !is AiWorkflowPhase.ReconRunning &&
            phase !is AiWorkflowPhase.ErrorFixing && assistantJob?.isActive != true &&
            PromptDetector.isCommandReadyPrompt(deviceContext.value.promptMode)
    }

    private fun launchConsoleShortcut(action: suspend () -> Unit) {
        if (surveyJob?.isActive == true || !canReadDevice()) {
            showToast("请先登录设备并等当前操作完成")
            return
        }
        surveyJob = viewModelScope.launch {
            _consoleShortcutBusy.value = true
            try {
                action()
            } finally {
                _consoleShortcutBusy.value = false
            }
        }
    }

    fun readConfiguration(export: Boolean) {
        val device = deviceContext.value
        val command = VendorAdapter.runningConfigCommand(device.vendor)
        if (command == null) {
            showToast("请先识别交换机厂商")
            return
        }
        if (export && pendingConfig != null) return
        launchConsoleShortcut {
            if (export) sessionManager.appendSystemLine("正在读取整机配置，完成后请选择本机保存位置。")
            val response = sessionManager.readRunningConfiguration(command, displayInTerminal = !export)
            val config = ConsoleOutput.runningConfiguration(response)
            if (config == null || connectionState.value !is ConnectionState.Connected) {
                val message = if (export) "未收到完整配置，未生成备份。" else "未收到完整配置，请查看终端回显。"
                sessionManager.appendSystemLine(message)
                showToast(message)
            } else if (export) {
                pendingConfig = config
                val name = device.hostname.ifBlank { "switch" }.replace(Regex("[^a-zA-Z0-9_.-]"), "_")
                val time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                _configExportName.value = "$name-running-config-$time.txt"
            }
        }
    }

    fun configPickerOpened() { _configExportName.value = null }

    fun finishConfigExport(uri: Uri?) {
        val config = pendingConfig
        pendingConfig = null
        _configExportName.value = null
        if (uri == null || config == null) return
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = appContext.contentResolver.openOutputStream(uri, "wt")
                        ?: error("无法打开目标文件")
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(config) }
                }.isSuccess
            }
            val message = if (saved) "整机配置已保存到本机" else "写入失败，请重新备份"
            sessionManager.appendSystemLine(message)
            showToast(message)
        }
    }

    fun returnToPreviousView() {
        val device = deviceContext.value
        if (device.promptMode != PromptMode.CONFIG) return
        val command = VendorAdapter.previousViewCommand(device.vendor) ?: return
        launchConsoleShortcut {
            val result = sessionManager.executeCommand(command)
            if (result.detectedPrompt?.mode == PromptMode.CONFIRM_PROMPT) {
                showToast("设备正在等待确认，请先检查终端提示")
            } else if (result.timedOut || result.cliError != null) {
                showToast("未能确认已返回上一级，请查看终端")
            }
        }
    }

    fun surveyPorts(full: Boolean) {
        if (surveyJob?.isActive == true) return
        if (!canReadDevice()) {
            showToast("请先登录设备并等当前操作完成")
            return
        }
        val device = deviceContext.value
        val queries = surveyCommands(device.vendor).let { if (full) it else it.take(1) }
        surveyJob = viewModelScope.launch {
            _portSurvey.value = PortSurvey(loading = true, device = device.summaryLabel)
            val findings = linkedMapOf<String, String>()
            try {
                for (query in queries) {
                    if (!canReadDevice()) break
                    val response = sessionManager.executeCommand(query.command)
                    findings[query.label] = when {
                        response.timedOut -> "设备响应超时"
                        response.cliError != null -> "命令返回错误，请查看终端"
                        else -> ConsoleOutput.mask(response.output).trim()
                    }
                    if (response.timedOut) break
                }
            } finally {
                if (connectionState.value is ConnectionState.Connected) {
                    _portSurvey.value = PortSurvey(device = device.summaryLabel, findings = findings,
                        error = if (findings.size < queries.size) "巡检提前停止，请查看终端。" else null)
                }
            }
        }
    }

    fun queryPortDetail(port: String) {
        if (!canReadDevice() || surveyJob?.isActive == true) return
        if (_portSurvey.value.ports.none { it.name == port }) return
        val cmd = portDetailCommand(deviceContext.value.vendor, port)
        surveyJob = viewModelScope.launch {
            _portSurvey.update { it.copy(loading = true) }
            try {
                sessionManager.executeCommand(cmd)
            } finally {
                _portSurvey.update { it.copy(loading = false) }
            }
        }
    }

    fun sharePortSurvey(): Intent? = runCatching {
        val survey = _portSurvey.value
        val dir = java.io.File(appContext.cacheDir, "exports").apply { mkdirs() }
        val file = java.io.File(dir, "巡检-${System.currentTimeMillis()}.csv")
        fun cell(value: String): String {
            val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$value" else value
            return "\"${safe.replace("\"", "\"\"")}\""
        }
        fun row(vararg cells: String) = cells.joinToString(",") { cell(it) }
        file.writeText(buildString {
            append('\uFEFF')
            appendLine(row("设备", "巡检时间", "项目", "回显"))
            val time = java.time.ZonedDateTime.now().toString()
            survey.findings.forEach { (label, output) ->
                appendLine(row(survey.device, time, label, output))
            }
        })
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "设备巡检报告")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }.getOrNull()

    fun switchBaudRate(baudRate: Int) {
        viewModelScope.launch {
            val res = sessionManager.switchBaudRate(baudRate)
            if (res.isSuccess) showToast("波特率已切换为 $baudRate")
            else showToast(res.exceptionOrNull()?.message ?: "切换失败")
        }
    }

    fun reInitializeDevice() {
        viewModelScope.launch {
            sessionManager.autoInitialize(
                initialBaud = deviceContext.value.detectedBaudRate,
                autoProbeBaud = llmConfig.value.autoProbeBaudRate
            )
        }
    }

    fun sendManualCommand(cmd: String) {
        if (cmd.any { it == '\r' || it == '\n' || (it.isISOControl() && it != '\t') }) {
            showToast("终端一次发送一条命令")
            return
        }
        val phase = workflowPhase.value
        if (phase is AiWorkflowPhase.Executing || phase is AiWorkflowPhase.Verifying ||
            phase is AiWorkflowPhase.ReconRunning || isInitializing.value ||
            assistantJob?.isActive == true || surveyJob?.isActive == true) {
            showToast("请等当前操作完成")
            return
        }
        viewModelScope.launch {
            sessionManager.sendManualLine(cmd)
        }
    }

    fun sendCtrlC() {
        if (_consoleShortcutBusy.value) return
        viewModelScope.launch {
            sessionManager.sendRawControl(byteArrayOf(0x03), "Ctrl+C")
        }
    }

    fun sendEnter() {
        if (_consoleShortcutBusy.value) return
        viewModelScope.launch {
            sessionManager.sendRawControl("\r\n".toByteArray(), "Enter")
        }
    }

    fun sendTab() {
        if (_consoleShortcutBusy.value) return
        viewModelScope.launch {
            sessionManager.sendRawControl("\t".toByteArray(), "Tab")
        }
    }

    fun sendQuestionMark() {
        if (_consoleShortcutBusy.value) return
        viewModelScope.launch {
            sessionManager.sendRawControl("?".toByteArray(), "?")
        }
    }

    fun clearTerminal() {
        sessionManager.clearTerminal()
    }

    fun startNewChat() {
        if (assistantJob?.isActive == true) return
        aiOrchestrator.startNewConversation()
    }

    // ---- WeChat-Style Push-To-Talk (PTT) & Conversational AI Controls ----

    fun startWeChatVoiceRecording() {
        val state = _voiceRecording.value
        if (state.active || state.transcribing || state.transcript.isNotEmpty()) return
        voiceController.stopTts()
        _voiceRecording.value = VoiceRecordingState(active = true, amplitude = 0.12f, elapsedMs = 0L)
        val started = audioRecorder.start(
            onAmplitude = { amp, elapsed ->
                _voiceRecording.update {
                    if (it.active) it.copy(amplitude = amp, elapsedMs = elapsed) else it
                }
            },
            onError = { err ->
                _voiceRecording.value = VoiceRecordingState()
                showToast(err)
            }
        )
        if (started) {
            recordingLimit = viewModelScope.launch {
                delay(60_000)
                finishWeChatVoiceRecording()
            }
        }
    }

    fun setVoiceCancelHover(hover: Boolean) {
        _voiceRecording.update { if (it.active) it.copy(cancelHover = hover) else it }
    }

    fun finishWeChatVoiceRecording() {
        val cur = _voiceRecording.value
        if (!cur.active) return

        if (cur.cancelHover) {
            cancelWeChatVoiceRecording()
            showToast("已取消录音")
            return
        }

        recordingLimit?.cancel()
        val pcm = audioRecorder.stopAndRead().getOrElse {
            _voiceRecording.value = VoiceRecordingState()
            showToast(it.message ?: "录音失败")
            return
        }
        _voiceRecording.value = VoiceRecordingState(transcribing = true)
        viewModelScope.launch {
            try {
                val text = OfflineSpeech.recognize(appContext, pcm)
                _voiceRecording.value = VoiceRecordingState(transcript = text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                _voiceRecording.value = VoiceRecordingState()
                showToast("设备无法加载离线语音库，请检查安装包")
            } catch (e: Exception) {
                _voiceRecording.value = VoiceRecordingState()
                showToast("离线识别失败：${e.message ?: "请重试"}")
            } finally {
                pcm.fill(0)
            }
        }
    }

    fun consumeTranscript() {
        _voiceRecording.update { it.copy(transcript = "") }
    }

    fun cancelWeChatVoiceRecording() {
        if (!_voiceRecording.value.active) return
        recordingLimit?.cancel()
        audioRecorder.stopAndDiscard()
        _voiceRecording.value = VoiceRecordingState()
    }

    fun submitChatInstruction(instruction: String, fromVoice: Boolean = false) {
        launchAssistant {
            aiOrchestrator.processUserInstruction(
                utterance = instruction,
                llmConfig = llmConfig.value,
                fromVoice = fromVoice,
                onSpeak = { voiceController.speak(it) }
            )
        }
    }

    fun confirmProposal(proposal: ChangeProposal, editedCommands: List<String>) {
        if (connectionState.value !is ConnectionState.Connected) {
            showToast("请先连接交换机 Console 口再下发配置")
            return
        }
        launchAssistant {
            aiOrchestrator.confirmAndExecuteProposal(
                proposal = proposal,
                editedCommands = editedCommands,
                llmConfig = llmConfig.value,
                onSpeak = { voiceController.speak(it) }
            )
        }
    }

    fun cancelProposal(proposalId: String) {
        aiOrchestrator.markProposalCancelled(proposalId)
        showToast("已取消本次变更，交换机配置未改动。")
    }

    fun executeSave(saveCommand: String, messageId: String? = null) {
        launchAssistant {
            aiOrchestrator.executeSaveConfiguration(
                saveCommand = saveCommand,
                messageId = messageId,
                onSpeak = { voiceController.speak(it) }
            )
        }
    }

    fun dismissWorkflowDialog() {
        aiOrchestrator.resetToIdle()
    }

    fun speakText(text: String) {
        voiceController.speak(text)
    }

    fun triggerRollback(snapshot: PortSnapshot) {
        if (connectionState.value !is ConnectionState.Connected) {
            showToast("请先连接交换机再执行回滚")
            return
        }
        aiOrchestrator.triggerSnapshotRollback(snapshot)
    }

    fun triggerLatestRollback() {
        val latest = snapshotRepo.latestSnapshot()
        if (latest == null) {
            showToast("暂无可回滚的配置快照")
            return
        }
        triggerRollback(latest)
    }

    fun deleteSnapshot(id: String) {
        snapshotRepo.deleteSnapshot(id)
    }

    fun inspectDeviceCompat() = DeviceCompatHelper.inspect(appContext)

    // ---- Settings & Audit Export ----

    fun toggleTtsEnabled() {
        val next = !llmConfig.value.ttsEnabled
        val updated = llmConfig.value.copy(ttsEnabled = next)
        settingsRepo.save(updated)
        voiceController.ttsEnabled = next
        if (!next) {
            voiceController.stopTts()
            showToast("🔇 已关闭 AI 语音播报")
        } else {
            showToast("🔊 已开启 AI 语音播报")
        }
    }

    fun saveLlmConfig(newConfig: LlmConfig) {
        settingsRepo.save(newConfig)
        voiceController.ttsEnabled = newConfig.ttsEnabled
        if (!newConfig.ttsEnabled) {
            voiceController.stopTts()
        }
        showToast("设置已保存")
    }

    fun testLlmConnection(config: LlmConfig) {
        viewModelScope.launch {
            _llmTestStatus.value = "正在测试 DeepSeek 接口连通性..."
            val res = llmClient.testConnection(config)
            _llmTestStatus.value = if (res.isSuccess) {
                "✅ 连接成功：${res.getOrDefault("OK").take(60)}"
            } else {
                "❌ 失败：${res.exceptionOrNull()?.message}"
            }
        }
    }

    fun buildExportAuditIntent(dateFilter: String? = null): Intent? {
        return runCatching {
            val file = auditRepo.exportToTextFile(dateFilter)
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "SwitchConsole AI 运维审计日志")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }

    fun clearAuditLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            auditRepo.clearAll()
        }
        showToast("审计日志已清空")
    }

    override fun onCleared() {
        super.onCleared()
        audioRecorder.stopAndDiscard()
        voiceController.release()
    }
}
