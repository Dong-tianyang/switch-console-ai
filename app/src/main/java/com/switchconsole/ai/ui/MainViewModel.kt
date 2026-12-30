package com.switchconsole.ai.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.switchconsole.ai.ai.AiOrchestrator
import com.switchconsole.ai.ai.OpenAiClient
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.BluetoothDeviceSummary
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.MockSwitchProfile
import com.switchconsole.ai.model.PortSnapshot
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.UsbDeviceSummary
import com.switchconsole.ai.serial.ConsoleSessionManager
import com.switchconsole.ai.storage.AuditLogRepository
import com.switchconsole.ai.storage.SettingsRepository
import com.switchconsole.ai.storage.SnapshotRepository
import com.switchconsole.ai.transport.BluetoothSppTransport
import com.switchconsole.ai.transport.MockSwitchTransport
import com.switchconsole.ai.transport.UsbSerialTransport
import com.switchconsole.ai.voice.VoiceController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    val settingsRepo = SettingsRepository(appContext)
    val snapshotRepo = SnapshotRepository(appContext)
    val auditRepo = AuditLogRepository(appContext)

    private val llmClient = OpenAiClient()
    val sessionManager = ConsoleSessionManager(auditRepo)
    val aiOrchestrator = AiOrchestrator(sessionManager, llmClient, snapshotRepo, auditRepo)
    private val voiceController = VoiceController(appContext)

    val connectionState: StateFlow<ConnectionState> = sessionManager.connectionState
    val deviceContext: StateFlow<DeviceContext> = sessionManager.deviceContext
    val terminalLines: StateFlow<List<TerminalLine>> = sessionManager.terminalLines
    val isInitializing: StateFlow<Boolean> = sessionManager.isInitializing
    val workflowPhase: StateFlow<AiWorkflowPhase> = aiOrchestrator.phase
    val llmConfig: StateFlow<LlmConfig> = settingsRepo.config
    val snapshots = snapshotRepo.snapshots
    val auditEntries = auditRepo.entries

    private val _usbDevices = MutableStateFlow<List<UsbDeviceSummary>>(emptyList())
    val usbDevices: StateFlow<List<UsbDeviceSummary>> = _usbDevices.asStateFlow()

    private val _btDevices = MutableStateFlow<List<BluetoothDeviceSummary>>(emptyList())
    val btDevices: StateFlow<List<BluetoothDeviceSummary>> = _btDevices.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _llmTestStatus = MutableStateFlow<String?>(null)
    val llmTestStatus: StateFlow<String?> = _llmTestStatus.asStateFlow()

    init {
        voiceController.ttsEnabled = llmConfig.value.ttsEnabled
        refreshDevices()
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

    fun connectUsb(deviceId: Int? = null, baudRate: Int = llmConfig.value.defaultBaudRate) {
        viewModelScope.launch {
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
            aiOrchestrator.resetToIdle()
            sessionManager.disconnect()
        }
    }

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
        viewModelScope.launch {
            sessionManager.sendManualLine(cmd)
        }
    }

    fun sendCtrlC() {
        viewModelScope.launch {
            sessionManager.sendRawControl(byteArrayOf(0x03), "Ctrl+C")
        }
    }

    fun sendEnter() {
        viewModelScope.launch {
            sessionManager.sendRawControl("\r\n".toByteArray(), "Enter")
        }
    }

    fun sendTab() {
        viewModelScope.launch {
            sessionManager.sendRawControl("\t".toByteArray(), "Tab")
        }
    }

    fun sendQuestionMark() {
        viewModelScope.launch {
            sessionManager.sendRawControl("?".toByteArray(), "?")
        }
    }

    fun clearTerminal() {
        sessionManager.clearTerminal()
    }

    // ---- Voice & AI Controls ----

    fun startVoiceListening(onNeedFallbackIntent: (Intent) -> Unit = {}) {
        if (connectionState.value !is ConnectionState.Connected) {
            showToast("请先连接交换机 Console 口（或选择模拟交换机）")
            return
        }
        aiOrchestrator.setListeningState(partialText = "", rmsDb = 0f)
        voiceController.startListening(
            onPartial = { partial ->
                aiOrchestrator.setListeningState(partialText = partial, rmsDb = 4f)
            },
            onRmsChanged = { rms ->
                val cur = workflowPhase.value
                val partial = if (cur is AiWorkflowPhase.Listening) cur.partialText else ""
                aiOrchestrator.setListeningState(partialText = partial, rmsDb = rms)
            },
            onFinalResult = { text ->
                submitNaturalLanguageInstruction(text)
            },
            onFallbackIntent = {
                aiOrchestrator.resetToIdle()
                onNeedFallbackIntent(voiceController.buildFallbackSpeechIntent())
            },
            onError = { err ->
                aiOrchestrator.resetToIdle()
                showToast(err)
            }
        )
    }

    fun inspectDeviceCompat() = com.switchconsole.ai.util.DeviceCompatHelper.inspect(appContext)

    fun stopVoiceListening() {
        voiceController.stopListening()
    }

    fun cancelVoiceListening() {
        voiceController.cancelListening()
        aiOrchestrator.resetToIdle()
    }

    fun submitNaturalLanguageInstruction(instruction: String) {
        if (connectionState.value !is ConnectionState.Connected) {
            showToast("请先连接交换机 Console 口（或选择模拟交换机）")
            return
        }
        viewModelScope.launch {
            aiOrchestrator.processUserInstruction(
                utterance = instruction,
                llmConfig = llmConfig.value,
                onSpeak = { voiceController.speak(it) }
            )
        }
    }

    fun confirmProposal(proposal: ChangeProposal, editedCommands: List<String>) {
        viewModelScope.launch {
            aiOrchestrator.confirmAndExecuteProposal(
                proposal = proposal,
                editedCommands = editedCommands,
                llmConfig = llmConfig.value,
                onSpeak = { voiceController.speak(it) }
            )
        }
    }

    fun cancelProposal() {
        aiOrchestrator.resetToIdle()
        showToast("已取消本次变更，交换机配置未改动。")
    }

    fun executeSave(saveCommand: String) {
        viewModelScope.launch {
            aiOrchestrator.executeSaveConfiguration(
                saveCommand = saveCommand,
                onSpeak = { voiceController.speak(it) }
            )
            showToast("已发送保存命令 ($saveCommand)")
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

    // ---- Settings & Audit Export ----

    fun saveLlmConfig(newConfig: LlmConfig) {
        settingsRepo.save(newConfig)
        voiceController.ttsEnabled = newConfig.ttsEnabled
        showToast("设置已保存")
    }

    fun testLlmConnection(config: LlmConfig) {
        viewModelScope.launch {
            _llmTestStatus.value = "正在测试模型接口连通性..."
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
        voiceController.release()
    }
}
