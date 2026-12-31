package com.switchconsole.ai.model

import java.util.UUID

enum class SwitchVendor(val displayName: String, val family: String) {
    HUAWEI("华为 (VRP)", "vrp"),
    H3C("华三 (Comware)", "comware"),
    ZTE_V3("中兴 (ZXR10 V3)", "zte_v3"),
    ZTE_V2("中兴 (ZXR10 V2)", "zte_v2"),
    CISCO("思科 (IOS/NX-OS)", "cisco"),
    RUIJIE("锐捷 (RGOS)", "ruijie"),
    GENERIC("通用类思科/国产 CLI", "generic"),
    UNKNOWN("未识别设备", "unknown")
}

enum class PromptMode(val label: String) {
    LOGIN("等待登录"),
    PASSWORD("等待密码"),
    USER_EXEC("用户视图"),
    PRIVILEGED_EXEC("特权视图"),
    CONFIG("配置视图"),
    MORE_PAGER("分页暂停"),
    CONFIRM_PROMPT("等待确认"),
    UNKNOWN("未知状态")
}

data class DeviceContext(
    val vendor: SwitchVendor = SwitchVendor.UNKNOWN,
    val model: String = "未探测",
    val osVersion: String = "未知版本",
    val hostname: String = "",
    val promptMode: PromptMode = PromptMode.UNKNOWN,
    val rawPrompt: String = "",
    val rawVersionOutput: String = "",
    val detectedBaudRate: Int = 9600,
    val pagingDisabled: Boolean = false
) {
    val summaryLabel: String
        get() = buildString {
            append(vendor.displayName)
            if (model.isNotBlank() && model != "未探测") {
                append(" · ")
                append(model)
            }
            if (hostname.isNotBlank()) {
                append(" (")
                append(hostname)
                append(")")
            }
        }
}

enum class ConnectionType(val label: String) {
    USB_SERIAL("USB Console"),
    BLUETOOTH_SPP("蓝牙串口"),
    MOCK_SWITCH("模拟交换机")
}

sealed class ConnectionState {
    data object Disconnected : ConnectionState()
    data class Connecting(val label: String) : ConnectionState()
    data class Connected(
        val type: ConnectionType,
        val label: String,
        val detail: String,
        val baudRate: Int
    ) : ConnectionState()
    data class Error(val message: String) : ConnectionState()
}

data class SerialConfig(
    val baudRate: Int = 9600,
    val dataBits: Int = 8,
    val stopBits: Int = 1,
    val parity: Int = 0 // 0=NONE
) {
    companion object {
        val COMMON_BAUD_RATES = listOf(9600, 115200, 38400, 19200, 57600)
    }
}

data class LlmPreset(
    val name: String,
    val baseUrl: String,
    val defaultModel: String
)

data class LlmConfig(
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val model: String = "deepseek-chat",
    val temperature: Double = 0.1,
    val ttsEnabled: Boolean = true,
    val autoProbeBaudRate: Boolean = true,
    val defaultBaudRate: Int = 9600,
    val extraSystemHint: String = "",
    // Optional cloud ASR (OpenAI /audio/transcriptions compatible, e.g. SiliconFlow SenseVoiceSmall)
    val asrBaseUrl: String = "https://api.siliconflow.cn/v1",
    val asrApiKey: String = "",
    val asrModel: String = "FunAudioLLM/SenseVoiceSmall"
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()

    val isCloudAsrConfigured: Boolean
        get() = asrBaseUrl.isNotBlank() && asrApiKey.isNotBlank() && asrModel.isNotBlank()

    companion object {
        const val DEEPSEEK_BASE_URL = "https://api.deepseek.com/v1"
        val PRESETS = listOf(
            LlmPreset("deepseek-chat (推荐)", DEEPSEEK_BASE_URL, "deepseek-chat"),
            LlmPreset("deepseek-reasoner (深度推理)", DEEPSEEK_BASE_URL, "deepseek-reasoner")
        )
        val ASR_PRESETS = listOf(
            LlmPreset("硅基流动 SenseVoice (中文推荐)", "https://api.siliconflow.cn/v1", "FunAudioLLM/SenseVoiceSmall"),
            LlmPreset("OpenAI Whisper", "https://api.openai.com/v1", "whisper-1")
        )
    }
}

enum class ChatRole {
    USER, ASSISTANT, SYSTEM
}

enum class ProposalCardStatus {
    PENDING, EXECUTING, EXECUTED, FAILED, CANCELLED
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val role: ChatRole,
    val text: String,
    val fromVoice: Boolean = false,
    val reconSteps: List<ReconTraceStep> = emptyList(),
    val proposal: ChangeProposal? = null,
    val proposalStatus: ProposalCardStatus = ProposalCardStatus.PENDING,
    val executionResult: ExecutionResult? = null,
    val saveCommand: String? = null,
    val isSaved: Boolean = false,
    val isError: Boolean = false,
    val isBlocked: Boolean = false,
    val blockedCommands: List<String> = emptyList(),
    val suggestKeyboardVoice: Boolean = false
)

data class VoiceRecordingState(
    val active: Boolean = false,
    val transcribing: Boolean = false,
    val cancelHover: Boolean = false,
    val amplitude: Float = 0.1f,
    val elapsedMs: Long = 0L,
    val partialText: String = ""
)

enum class LldpRiskLevel(val label: String) {
    NONE("无级联风险"),
    CAUTION("注意：检测到对端设备"),
    CRITICAL("高危：疑似上联/级联核心设备")
}

data class LldpAnalysis(
    val level: LldpRiskLevel,
    val summary: String,
    val detectedDevices: List<String> = emptyList()
)

data class ChangeProposal(
    val id: String = UUID.randomUUID().toString(),
    val userUtterance: String,
    val deviceSummary: String,
    val targetInterface: String,
    val currentPortConfig: String,
    val lldpAnalysis: LldpAnalysis,
    val commands: List<String>,
    val rollbackCommands: List<String>,
    val rationale: String,
    val isCorrection: Boolean = false,
    val previousError: String? = null,
    val isRollback: Boolean = false
)

data class ExecutionResult(
    val success: Boolean,
    val executedCommands: List<String>,
    val failedCommand: String? = null,
    val errorOutput: String? = null,
    val verificationOutput: String = "",
    val summary: String = "",
    val spokenSummary: String = "",
    val snapshotId: String? = null
)

data class PortSnapshot(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val vendor: SwitchVendor,
    val deviceName: String,
    val interfaceName: String,
    val previousConfig: String,
    val rollbackCommands: List<String>,
    val appliedCommands: List<String>,
    val userUtterance: String
)

enum class AuditCategory(val label: String) {
    SERIAL_IO("串口交互"),
    VOICE_INPUT("语音指令"),
    AI_RECON("AI侦察"),
    AI_PROPOSAL("变更提案"),
    EXECUTION("配置执行"),
    SAFETY_BLOCK("安全拦截"),
    ROLLBACK("配置回滚"),
    SYSTEM("系统事件")
}

data class AuditEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val dateKey: String,
    val deviceName: String,
    val vendor: String,
    val category: AuditCategory,
    val summary: String,
    val detail: String = ""
)

enum class TerminalLineType {
    RX, TX, SYSTEM, AI, ERROR, WARNING
}

data class TerminalLine(
    val id: Long,
    val timestampMs: Long = System.currentTimeMillis(),
    val text: String,
    val type: TerminalLineType
)

data class ReconTraceStep(
    val command: String,
    val outputPreview: String,
    val isError: Boolean = false
)

sealed class AiWorkflowPhase {
    data object Idle : AiWorkflowPhase()
    data class Listening(val partialText: String = "", val rmsDb: Float = 0f) : AiWorkflowPhase()
    data class ReconRunning(
        val utterance: String,
        val statusText: String,
        val steps: List<ReconTraceStep> = emptyList()
    ) : AiWorkflowPhase()
    data class ProposingChange(
        val proposal: ChangeProposal,
        val reconSteps: List<ReconTraceStep> = emptyList()
    ) : AiWorkflowPhase()
    data class Executing(
        val proposal: ChangeProposal,
        val currentIndex: Int,
        val total: Int,
        val currentCommand: String
    ) : AiWorkflowPhase()
    data class Verifying(val targetInterface: String) : AiWorkflowPhase()
    data class ErrorFixing(
        val failedCommand: String,
        val errorText: String
    ) : AiWorkflowPhase()
    data class ReadonlyResult(
        val utterance: String,
        val summary: String,
        val spokenSummary: String,
        val details: String,
        val reconSteps: List<ReconTraceStep> = emptyList()
    ) : AiWorkflowPhase()
    data class ExecutionCompleted(
        val result: ExecutionResult,
        val saveCommand: String
    ) : AiWorkflowPhase()
    data class Blocked(
        val title: String,
        val reason: String,
        val blockedCommands: List<String> = emptyList()
    ) : AiWorkflowPhase()
    data class Error(val message: String) : AiWorkflowPhase()
}

data class UsbDeviceSummary(
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val chipFamily: String,
    val productName: String,
    val hasPermission: Boolean
)

data class BluetoothDeviceSummary(
    val name: String,
    val address: String
)

enum class MockSwitchProfile(
    val displayName: String,
    val vendor: SwitchVendor,
    val description: String
) {
    ZTE_V3(
        "中兴 ZXR10 5950 / 9904 (V3)",
        SwitchVendor.ZTE_V3,
        "新 V3 switchvlan-configuration / gei-0/1/1/1 语法，含核心上联 LLDP"
    ),
    HUAWEI_VRP(
        "华为 S5735 (VRP)",
        SwitchVendor.HUAWEI,
        "GE0/0/1 为 Trunk（测冲突清理），GE0/0/24 有核心上联 LLDP"
    ),
    H3C_COMWARE(
        "华三 S5130S (Comware V7)",
        SwitchVendor.H3C,
        "GE1/0/1 为 Trunk，GE1/0/2 接 AP 邻居，GE1/0/24 为汇聚上联"
    )
}
