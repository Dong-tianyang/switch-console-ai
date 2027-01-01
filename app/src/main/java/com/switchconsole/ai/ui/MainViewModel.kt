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
import com.switchconsole.ai.model.ChatMessage
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.MockSwitchProfile
import com.switchconsole.ai.model.PortSnapshot
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.UsbDeviceSummary
import com.switchconsole.ai.model.VoiceRecordingState
import com.switchconsole.ai.serial.ConsoleSessionManager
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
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

    private var recordingLimit: Job? = null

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

    fun startNewChat() {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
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
        viewModelScope.launch {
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
