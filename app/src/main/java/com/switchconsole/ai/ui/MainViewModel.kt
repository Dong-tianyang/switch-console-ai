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
import com.switchconsole.ai.voice.CloudAsrClient
import com.switchconsole.ai.voice.VoiceController
import com.switchconsole.ai.voice.WeChatAudioRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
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
    private val audioRecorder = WeChatAudioRecorder(appContext.cacheDir)
    private val cloudAsrClient = CloudAsrClient()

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

    private var usingCloudAsrForCurrentPress = false
    private var inlineTimerJob: Job? = null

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
        voiceController.stopTts()
        val cfg = llmConfig.value
        usingCloudAsrForCurrentPress = cfg.isCloudAsrConfigured

        if (usingCloudAsrForCurrentPress) {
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
            if (!started) {
                _voiceRecording.value = VoiceRecordingState()
            }
        } else {
            // Inline system speech (NEVER pops up broken Xiaomi RecognizerIntent white dialog)
            _voiceRecording.value = VoiceRecordingState(active = true, amplitude = 0.15f, elapsedMs = 0L)
            val startMs = System.currentTimeMillis()
            inlineTimerJob?.cancel()
            inlineTimerJob = viewModelScope.launch {
                while (isActive && _voiceRecording.value.active) {
                    _voiceRecording.update { it.copy(elapsedMs = System.currentTimeMillis() - startMs) }
                    delay(100)
                }
            }
            voiceController.startInlineSystemSpeech(
                onPartial = { partial ->
                    _voiceRecording.update { it.copy(partialText = partial) }
                },
                onAmplitude = { amp ->
                    _voiceRecording.update { it.copy(amplitude = amp) }
                },
                onFinalResult = { text ->
                    inlineTimerJob?.cancel()
                    _voiceRecording.value = VoiceRecordingState()
                    submitChatInstruction(text, fromVoice = true)
                },
                onSystemSpeechUnsupported = { msg ->
                    inlineTimerJob?.cancel()
                    _voiceRecording.value = VoiceRecordingState()
                    aiOrchestrator.appendAssistantHint(
                        text = msg,
                        isError = false,
                        suggestKeyboardVoice = true
                    )
                }
            )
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
            showToast("已取消语音发送")
            return
        }

        if (usingCloudAsrForCurrentPress) {
            val wavRes = audioRecorder.stopAndSaveWav()
            if (wavRes.isFailure) {
                _voiceRecording.value = VoiceRecordingState()
                showToast(wavRes.exceptionOrNull()?.message ?: "说话时间太短")
                return
            }
            val wavFile = wavRes.getOrThrow()
            _voiceRecording.value = VoiceRecordingState(active = false, transcribing = true)
            viewModelScope.launch {
                val asrRes = cloudAsrClient.transcribe(wavFile, llmConfig.value)
                _voiceRecording.value = VoiceRecordingState()
                if (asrRes.isSuccess) {
                    val recognized = asrRes.getOrThrow()
                    submitChatInstruction(recognized, fromVoice = true)
                } else {
                    aiOrchestrator.appendAssistantHint(
                        text = "云端语音转文字失败：${asrRes.exceptionOrNull()?.message}\n你可以检查「设置」里的语音 API Key，或直接点击键盘图标使用手机输入法语音。",
                        isError = true,
                        suggestKeyboardVoice = true
                    )
                }
            }
        } else {
            inlineTimerJob?.cancel()
            val elapsed = cur.elapsedMs
            if (elapsed < 400L) {
                voiceController.cancelInlineSystemSpeech()
                _voiceRecording.value = VoiceRecordingState()
                showToast("说话时间太短，请按住不放说完再松开")
                return
            }
            _voiceRecording.value = VoiceRecordingState(active = false, transcribing = true)
            voiceController.stopInlineSystemSpeech()
            // Safety timeout in case ROM speech engine never emits onResults/onError
            viewModelScope.launch {
                delay(4000)
                if (_voiceRecording.value.transcribing) {
                    voiceController.cancelInlineSystemSpeech()
                    _voiceRecording.value = VoiceRecordingState()
                    aiOrchestrator.appendAssistantHint(
                        text = "系统语音识别未响应。建议在「设置」中配置硅基流动 SenseVoice 云端语音（彻底适配小米 15），或点击左下角切换文字框使用输入法语音键。",
                        suggestKeyboardVoice = true
                    )
                }
            }
        }
    }

    fun cancelWeChatVoiceRecording() {
        inlineTimerJob?.cancel()
        if (usingCloudAsrForCurrentPress) {
            audioRecorder.stopAndDiscard()
        } else {
            voiceController.cancelInlineSystemSpeech()
        }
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
