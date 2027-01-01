package com.switchconsole.ai.ai

import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.AuditCategory
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ChatMessage
import com.switchconsole.ai.model.ChatRole
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.ExecutionResult
import com.switchconsole.ai.model.LldpAnalysis
import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.PortSnapshot
import com.switchconsole.ai.model.ProposalCardStatus
import com.switchconsole.ai.model.ReconTraceStep
import com.switchconsole.ai.model.TerminalLineType
import com.switchconsole.ai.safety.SafetyGuard
import com.switchconsole.ai.serial.ConsoleSessionManager
import com.switchconsole.ai.serial.PromptDetector
import com.switchconsole.ai.serial.ConsoleOutput
import com.switchconsole.ai.model.PromptMode
import com.switchconsole.ai.serial.VendorAdapter
import com.switchconsole.ai.storage.AuditLogRepository
import com.switchconsole.ai.storage.SnapshotRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * 多轮对话式 ReAct 调度引擎：
 * 1. 用户语音/文字只进入「AI 对话区」，绝不直接污染交换机串口终端
 * 2. 支持多轮对话探讨：AI 可先做只读侦察并用中文汇报现状与确认目的
 * 3. 确认目的后在对话流中生成【CLI 变更确认卡片】，人工核对/微调并点击确认后才逐行下发
 * 4. 下发报错立即中止并自动交回 AI 纠错再出确认卡片；成功自动核验并附一键保存按钮
 */
class AiOrchestrator(
    private val sessionManager: ConsoleSessionManager,
    private val llmClient: LlmClient,
    private val snapshotRepository: SnapshotRepository,
    private val auditLogger: AuditLogRepository? = null
) {
    private val _phase = MutableStateFlow<AiWorkflowPhase>(AiWorkflowPhase.Idle)
    val phase: StateFlow<AiWorkflowPhase> = _phase.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(
        listOf(
            ChatMessage(
                role = ChatRole.ASSISTANT,
                text = "可以查询设备状态，也可以输入配置需求。变更命令会先交给你确认。"
            )
        )
    )
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private var activeConversation: JSONArray = JSONArray()
    private var conversationInitialized = false
    private var collectedLldpOutputs = StringBuilder()
    private var lastReconSteps = mutableListOf<ReconTraceStep>()

    fun resetToIdle() {
        _phase.value = AiWorkflowPhase.Idle
    }

    fun startNewConversation() {
        activeConversation = JSONArray()
        conversationInitialized = false
        collectedLldpOutputs.clear()
        lastReconSteps.clear()
        _phase.value = AiWorkflowPhase.Idle
        _chatMessages.value = listOf(
            ChatMessage(
                role = ChatRole.ASSISTANT,
                text = "已开启新对话。请说出或输入你的需求，我会先结合当前交换机状态与你确认方案。"
            )
        )
    }

    fun appendAssistantHint(text: String, isError: Boolean = false) {
        appendChat(
            ChatMessage(
                role = ChatRole.ASSISTANT,
                text = text,
                isError = isError,
            )
        )
    }

    fun setListeningState(partialText: String, rmsDb: Float) {
        _phase.value = AiWorkflowPhase.Listening(partialText = partialText, rmsDb = rmsDb)
    }

    /** Avoid sending AI-generated CLI commands while the serial console is at a login or other non-CLI prompt. */
    private fun commandPromptBlockMessage(): String? {
        if (sessionManager.connectionState.value !is ConnectionState.Connected) return "请先连接交换机。"
        val device = sessionManager.deviceContext.value
        if (PromptDetector.isCommandReadyPrompt(device.promptMode)) return null

        val currentPrompt = device.promptMode.label
        return "当前状态为 $currentPrompt，助手没有发送命令。请在终端完成交互后重新探测。"
    }

    /**
     * 发送一条自然语言对话消息（来自语音转文字或手动输入），保留多轮上下文进行探讨与确认。
     */
    suspend fun processUserInstruction(
        utterance: String,
        llmConfig: LlmConfig,
        fromVoice: Boolean = false,
        onSpeak: (String) -> Unit = {}
    ) {
        val text = utterance.trim()
        if (text.isEmpty()) {
            _phase.value = AiWorkflowPhase.Idle
            return
        }

        val device = sessionManager.deviceContext.value
        val deviceName = device.hostname.ifBlank { device.model }

        // User bubble appears ONLY in AI Chat — NEVER dumped into the switch CLI terminal!
        appendChat(ChatMessage(role = ChatRole.USER, text = text, fromVoice = fromVoice))

        auditLogger?.log(
            deviceName = deviceName,
            vendor = device.vendor.displayName,
            category = AuditCategory.VOICE_INPUT,
            summary = "对话输入: $text"
        )

        commandPromptBlockMessage()?.let { message ->
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }

        // 1. Voice/text rollback trigger
        if (isRollbackIntent(text)) {
            triggerLatestSnapshotRollback(text)
            return
        }

        // 2. Hardcoded voice safety pre-check
        val intentSafety = SafetyGuard.checkVoiceIntent(text)
        if (!intentSafety.allowed) {
            auditLogger?.log(
                deviceName = deviceName,
                vendor = device.vendor.displayName,
                category = AuditCategory.SAFETY_BLOCK,
                summary = intentSafety.reason,
                detail = text
            )
            appendChat(
                ChatMessage(
                    role = ChatRole.ASSISTANT,
                    text = "🛡 ${intentSafety.reason}\n如需执行高危操作，请切到「串口终端」手动输入。",
                    isBlocked = true,
                    blockedCommands = intentSafety.blockedCommands
                )
            )
            _phase.value = AiWorkflowPhase.Blocked(
                title = "高危操作已拦截",
                reason = intentSafety.reason,
                blockedCommands = intentSafety.blockedCommands
            )
            onSpeak("该操作属于高危操作，已被安全规则拦截。")
            return
        }

        if (!llmConfig.isConfigured && device.vendor == com.switchconsole.ai.model.SwitchVendor.HUAWEI &&
            ConsoleIntent.matches(text)) {
            inspectLocalConsole(text)
            return
        }

        if (!llmConfig.isConfigured) {
            val msg = "尚未配置 DeepSeek API Key，请前往底部「设置」填入 API Key；弱网/无网时可切到「串口终端」手动敲命令。"
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = msg, isError = true))
            _phase.value = AiWorkflowPhase.Error(msg)
            return
        }

        // 3. Initialize or refresh system prompt with latest device fingerprint while preserving multi-turn history
        val consoleOnly = ConsoleIntent.matches(text)
        if (consoleOnly) {
            activeConversation = JSONArray()
            conversationInitialized = false
        }
        val context = if (consoleOnly) device.copy(rawVersionOutput = "") else device
        val freshSystemPrompt = AiPrompts.buildSystemPrompt(context, llmConfig.extraSystemHint)
        if (!conversationInitialized || activeConversation.length() == 0) {
            activeConversation = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", freshSystemPrompt))
            }
            conversationInitialized = true
        } else {
            // Update index 0 system prompt with latest live device fingerprint
            activeConversation.put(0, JSONObject().put("role", "system").put("content", freshSystemPrompt))
        }

        activeConversation.put(
            JSONObject()
                .put("role", "user")
                .put("content", text)
        )

        lastReconSteps.clear()
        runReActLoop(utterance = text, llmConfig = llmConfig, onSpeak = onSpeak, isCorrection = false, previousError = null)
    }

    private suspend fun inspectLocalConsole(text: String) {
        val device = sessionManager.deviceContext.value
        _phase.value = AiWorkflowPhase.ReconRunning(text, "正在读取 Console 0 认证方式", emptyList())
        val response = sessionManager.executeCommand(ConsoleIntent.query)
        val mode = ConsoleOutput.consoleAuth(response.output)
        if (response.timedOut || response.cliError != null || !PromptDetector.isCommandReadyPrompt(response.detectedPrompt) || mode == null) {
            stop("无法确认 Console 0 认证方式，请在终端查看回显。未修改配置。")
            return
        }
        if (mode != "password" || !ConsoleIntent.remove(text)) {
            appendAssistantHint("本地查询 · Console 0 当前认证方式为 $mode。未修改配置。")
            _phase.value = AiWorkflowPhase.Idle
            return
        }
        val proposal = ChangeProposal(
            userUtterance = text, deviceSummary = device.summaryLabel, targetInterface = "Console 0",
            currentPortConfig = "authentication-mode password",
            lldpAnalysis = LldpAnalysis(LldpRiskLevel.NONE, ""),
            commands = ConsoleIntent.plan, rollbackCommands = emptyList(),
            rationale = "当前为密码认证。关闭后，能接触串口的人可直接登录。恢复密码需手动设置。"
        )
        appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = "本地方案 · 请核对 Console 0 变更", proposal = proposal))
        _phase.value = AiWorkflowPhase.ProposingChange(proposal = proposal)
    }

    fun triggerSnapshotRollback(snapshot: PortSnapshot, triggerReason: String = "一键回滚端口配置") {
        val device = sessionManager.deviceContext.value
        if (device.vendor != snapshot.vendor || !device.hostname.equals(snapshot.deviceName, true)) {
            stop("当前设备与快照中的设备不一致。请核对设备后再回滚。")
            return
        }
        val proposal = ChangeProposal(
            userUtterance = triggerReason,
            deviceSummary = "${snapshot.vendor.displayName} · ${snapshot.deviceName}",
            targetInterface = snapshot.interfaceName,
            currentPortConfig = "准备恢复至以下修改前原配置：\n${snapshot.previousConfig}",
            lldpAnalysis = LldpAnalysis(LldpRiskLevel.NONE, "回滚操作：将恢复修改前原配置。"),
            commands = snapshot.rollbackCommands,
            rollbackCommands = snapshot.appliedCommands,
            rationale = "根据本地快照（${snapshot.interfaceName}）恢复至修改前配置，原操作：${snapshot.userUtterance}",
            isRollback = true
        )
        auditLogger?.log(
            deviceName = device.hostname.ifBlank { snapshot.deviceName },
            vendor = snapshot.vendor.displayName,
            category = AuditCategory.ROLLBACK,
            summary = "触发端口 ${snapshot.interfaceName} 回滚确认",
            detail = snapshot.rollbackCommands.joinToString("\n")
        )
        appendChat(
            ChatMessage(
                role = ChatRole.ASSISTANT,
                text = "已调取 ${snapshot.interfaceName} 的修改前配置快照，请核对回滚命令后点击【确认执行】：",
                proposal = proposal,
                proposalStatus = ProposalCardStatus.PENDING
            )
        )
        _phase.value = AiWorkflowPhase.ProposingChange(proposal = proposal)
    }

    private fun triggerLatestSnapshotRollback(utterance: String) {
        val latest = snapshotRepository.latestSnapshot()
        if (latest == null) {
            val msg = "本地暂无可回滚的端口配置快照。"
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = msg))
            _phase.value = AiWorkflowPhase.Error(msg)
            return
        }
        triggerSnapshotRollback(latest, triggerReason = "回滚：$utterance")
    }

    private fun isRollbackIntent(text: String): Boolean {
        return Regex("(撤销|回滚|恢复刚才|还原刚才|撤回刚才)").containsMatchIn(text)
    }

    private suspend fun runReActLoop(
        utterance: String,
        llmConfig: LlmConfig,
        onSpeak: (String) -> Unit,
        isCorrection: Boolean,
        previousError: String?
    ) {
        val allTools = AiPrompts.buildToolsSchema()
        val finalTools = JSONArray().apply {
            for (i in 0 until allTools.length()) {
                val t = allTools.getJSONObject(i)
                val fnName = t.optJSONObject("function")?.optString("name")
                if (fnName != "run_readonly_command") put(t)
            }
        }
        val device = sessionManager.deviceContext.value
        val deviceName = device.hostname.ifBlank { device.model }
        val maxTurns = if (isCorrection) 4 else 8
        var consecutiveReconFailures = 0

        for (turn in 1..maxTurns) {
            val forceConverge = (turn == maxTurns) || (consecutiveReconFailures >= 2)
            _phase.value = AiWorkflowPhase.ReconRunning(
                utterance = utterance,
                statusText = when {
                    isCorrection -> "正在分析报错（第 $turn 轮）..."
                    forceConverge -> "正在整理结果..."
                    else -> "正在查询设备（第 $turn 轮）..."
                },
                steps = lastReconSteps.toList()
            )

            sanitizeConversationHistory()
            val toolsForTurn = if (forceConverge) finalTools else allTools
            val respResult = llmClient.chatWithTools(llmConfig, activeConversation, toolsForTurn)
            if (respResult.isFailure) {
                val errMsg = respResult.exceptionOrNull()?.message ?: "AI 调用失败"
                appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = "调用 DeepSeek 失败：$errMsg", isError = true))
                _phase.value = AiWorkflowPhase.Error(errMsg)
                return
            }

            val assistantResp = respResult.getOrThrow()
            activeConversation.put(assistantResp.rawMessageJson)

            if (assistantResp.toolCalls.isEmpty()) {
                // Conversational reply (discussion / clarification / intent confirmation)!
                val replyText = assistantResp.content.ifBlank { "好的，请告诉我更多细节，或者确认是否需要我生成命令行。" }
                appendChat(
                    ChatMessage(
                        role = ChatRole.ASSISTANT,
                        text = replyText,
                        reconSteps = lastReconSteps.toList()
                    )
                )
                _phase.value = AiWorkflowPhase.Idle
                onSpeak(replyText.take(80))
                return
            }

            // Track answered tool_call_ids so EVERY tool_call in assistantResp gets a role=tool message before returning
            val answeredIds = mutableSetOf<String>()
            fun respondToToolCall(callId: String, content: String) {
                if (answeredIds.add(callId)) {
                    activeConversation.put(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", callId)
                            .put("content", content)
                    )
                }
            }
            fun closeRemainingToolCalls(reason: String) {
                for (remaining in assistantResp.toolCalls) {
                    if (remaining.id !in answeredIds) {
                        respondToToolCall(remaining.id, reason)
                    }
                }
            }

            for (call in assistantResp.toolCalls) {
                when (call.name) {
                    "run_readonly_command" -> {
                        val cmd = call.argumentsJson.optString("command", "").trim()
                        val purpose = call.argumentsJson.optString("purpose", "侦察现网信息")

                        commandPromptBlockMessage()?.let { message ->
                            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
                            _phase.value = AiWorkflowPhase.Error(message)
                            return
                        }

                        if (ConsoleIntent.matches(utterance) && !cmd.equals(ConsoleIntent.query, true)) {
                            respondToToolCall(call.id, "Only use: " + ConsoleIntent.query)
                            consecutiveReconFailures++
                            continue
                        }
                        val safety = SafetyGuard.validateReadOnlyCommand(cmd)
                        val toolOutput: String
                        if (!safety.allowed) {
                            consecutiveReconFailures++
                            toolOutput = "BLOCKED BY SAFETY GUARD: ${safety.reason}\n" +
                                "提示：只读侦察禁止进入配置视图，请勿重复尝试；请直接基于已有报错调用 propose_config_change 给出修正方案，或直接用中文向用户说明。"
                            lastReconSteps.add(ReconTraceStep(cmd, "BLOCKED BY SAFETY GUARD: ${safety.reason}", isError = true))
                            auditLogger?.log(
                                deviceName = deviceName,
                                vendor = device.vendor.displayName,
                                category = AuditCategory.SAFETY_BLOCK,
                                summary = "拦截 AI 非只读侦察命令: $cmd",
                                detail = safety.reason
                            )
                        } else if (sessionManager.connectionState.value !is ConnectionState.Connected) {
                            consecutiveReconFailures++
                            toolOutput = "SWITCH NOT CONNECTED: 请先连接交换机 Console 口后再采集现网状态。"
                            lastReconSteps.add(ReconTraceStep(cmd, toolOutput, isError = true))
                        } else {
                            _phase.value = AiWorkflowPhase.ReconRunning(
                                utterance = utterance,
                                statusText = "只读侦察：$purpose ($cmd)",
                                steps = lastReconSteps.toList()
                            )
                            val cmdResp = sessionManager.executeCommand(cmd, timeoutMs = 5000L, autoHandlePager = true)
                            if (cmdResp.timedOut || !PromptDetector.isCommandReadyPrompt(cmdResp.detectedPrompt)) {
                                closeRemainingToolCalls("SESSION_NOT_READY")
                                stop("查询中断，请检查终端提示并重新探测。")
                                return
                            }
                            val rawOutput = cmdResp.output.ifBlank { "(无回显)" }
                            val safeOutput = if (ConsoleIntent.matches(utterance)) {
                                "Console 0 authentication = " + (ConsoleOutput.consoleAuth(rawOutput) ?: "unknown")
                            } else ConsoleOutput.mask(rawOutput).take(3500)
                            if (cmdResp.cliError != null) {
                                consecutiveReconFailures++
                                toolOutput = "$safeOutput\n提示：该只读命令在当前视图报错，请勿重复试探；请直接调用 propose_config_change 给出修正方案或直接用中文回复。"
                            } else {
                                consecutiveReconFailures = 0
                                toolOutput = safeOutput
                            }
                            if (cmd.contains("lldp", ignoreCase = true) || cmd.contains("cdp", ignoreCase = true)) {
                                collectedLldpOutputs.appendLine(safeOutput)
                            }
                            lastReconSteps.add(
                                ReconTraceStep(
                                    command = cmd,
                                    outputPreview = safeOutput.lines().take(3).joinToString(" | ").take(140),
                                    isError = cmdResp.cliError != null
                                )
                            )
                            auditLogger?.log(
                                deviceName = deviceName,
                                vendor = device.vendor.displayName,
                                category = AuditCategory.AI_RECON,
                                summary = "只读侦察: $cmd ($purpose)",
                                detail = safeOutput.take(1200)
                            )
                        }

                        respondToToolCall(call.id, toolOutput)
                    }

                    "answer_readonly_query" -> {
                        val summary = call.argumentsJson.optString("summary", "查询完成")
                        val spoken = call.argumentsJson.optString("spoken_summary", summary.take(80))
                        val details = call.argumentsJson.optString("details", "")
                        val fullText = if (details.isNotBlank()) "$summary\n\n$details" else summary
                        respondToToolCall(call.id, "READONLY_ANSWER_DELIVERED")
                        closeRemainingToolCalls("SKIPPED_AFTER_READONLY_ANSWER")

                        auditLogger?.log(
                            deviceName = deviceName,
                            vendor = device.vendor.displayName,
                            category = AuditCategory.AI_RECON,
                            summary = "只读查询结论: ${summary.take(120)}",
                            detail = fullText
                        )
                        appendChat(
                            ChatMessage(
                                role = ChatRole.ASSISTANT,
                                text = fullText,
                                reconSteps = lastReconSteps.toList()
                            )
                        )
                        _phase.value = AiWorkflowPhase.ReadonlyResult(
                            utterance = utterance,
                            summary = summary,
                            spokenSummary = spoken,
                            details = details,
                            reconSteps = lastReconSteps.toList()
                        )
                        onSpeak(spoken)
                        return
                    }

                    "propose_config_change" -> {
                        commandPromptBlockMessage()?.let { message ->
                            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
                            _phase.value = AiWorkflowPhase.Error(message)
                            return
                        }
                        val targetIntf = call.argumentsJson.optString("target_interface", "目标端口")
                        val currentCfg = call.argumentsJson.optString("current_port_config", "（未采集到当前配置）")
                        val lldpHint = call.argumentsJson.optString("lldp_warning", "")
                        val rationale = call.argumentsJson.optString("rationale", "")
                        val commands = jsonArrayToStrings(call.argumentsJson.optJSONArray("commands"))
                        val rollback = jsonArrayToStrings(call.argumentsJson.optJSONArray("rollback_commands"))

                        val cfgSafety = SafetyGuard.validateConfigCommands(commands)
                        if (!cfgSafety.allowed) {
                            respondToToolCall(call.id, "BLOCKED_BY_SAFETY_GUARD: ${cfgSafety.reason}")
                            closeRemainingToolCalls("SKIPPED_AFTER_SAFETY_BLOCK")
                            auditLogger?.log(
                                deviceName = deviceName,
                                vendor = device.vendor.displayName,
                                category = AuditCategory.SAFETY_BLOCK,
                                summary = "拦截 AI 生成的高危配置命令",
                                detail = "${cfgSafety.reason}\n命令:\n${commands.joinToString("\n")}"
                            )
                            appendChat(
                                ChatMessage(
                                    role = ChatRole.ASSISTANT,
                                    text = "🛡 已拦截高危配置方案：${cfgSafety.reason}",
                                    isBlocked = true,
                                    blockedCommands = cfgSafety.blockedCommands
                                )
                            )
                            _phase.value = AiWorkflowPhase.Blocked(
                                title = "高危配置命令已拦截",
                                reason = cfgSafety.reason,
                                blockedCommands = cfgSafety.blockedCommands
                            )
                            onSpeak("AI 生成的方案包含高危命令，已被安全规则拦截。")
                            return
                        }

                        respondToToolCall(call.id, "PROPOSAL_SHOWN_TO_USER_AWAITING_CONFIRMATION")
                        closeRemainingToolCalls("SKIPPED_AWAITING_USER_CONFIRMATION")

                        val lldpAnalysis = SafetyGuard.analyzeLldpRisk(
                            targetInterface = targetIntf,
                            lldpRawOutput = collectedLldpOutputs.toString(),
                            aiWarningHint = lldpHint
                        )

                        val proposal = ChangeProposal(
                            userUtterance = utterance,
                            deviceSummary = device.summaryLabel,
                            targetInterface = targetIntf,
                            currentPortConfig = currentCfg,
                            lldpAnalysis = lldpAnalysis,
                            commands = commands,
                            rollbackCommands = rollback,
                            rationale = rationale,
                            isCorrection = isCorrection,
                            previousError = previousError
                        )

                        auditLogger?.log(
                            deviceName = deviceName,
                            vendor = device.vendor.displayName,
                            category = AuditCategory.AI_PROPOSAL,
                            summary = "生成变更确认卡片: $targetIntf (${commands.size} 条命令)",
                            detail = "LLDP风险: ${lldpAnalysis.level.label}\n命令:\n${commands.joinToString("\n")}"
                        )

                        val introText = if (isCorrection) {
                            "我已根据刚才的交换机报错重新修正了方案，请核对下方命令行后确认执行："
                        } else {
                            "已完成现网侦察并生成 **$targetIntf** 的配置方案，请确认下方命令行（支持微调）无误后再执行："
                        }

                        appendChat(
                            ChatMessage(
                                role = ChatRole.ASSISTANT,
                                text = introText,
                                reconSteps = lastReconSteps.toList(),
                                proposal = proposal,
                                proposalStatus = ProposalCardStatus.PENDING
                            )
                        )
                        _phase.value = AiWorkflowPhase.ProposingChange(
                            proposal = proposal,
                            reconSteps = lastReconSteps.toList()
                        )
                        if (lldpAnalysis.level == LldpRiskLevel.CRITICAL) {
                            onSpeak("警告，目标端口检测到上联级联设备，请务必核对后再决定是否执行。")
                        } else {
                            onSpeak("已生成 $targetIntf 的配置命令行，请在对话卡片中确认后执行。")
                        }
                        return
                    }

                    else -> {
                        respondToToolCall(call.id, "UNKNOWN_TOOL: ${call.name}")
                    }
                }
            }
        }

        val limitMsg = "AI 分析轮次已达上限，请补充更具体的信息，或直接切到「交换机终端」手动执行。"
        appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = limitMsg, isError = true))
        _phase.value = AiWorkflowPhase.Error(limitMsg)
    }

    /**
     * 协议自愈兜底：确保发给 DeepSeek 的对话历史中，每条带 tool_calls 的 assistant 消息
     * 后面都严格紧跟所有对应 tool_call_id 的 role=tool 消息，彻底杜绝 HTTP 400。
     */
    private fun sanitizeConversationHistory() {
        val repaired = JSONArray()
        var i = 0
        val len = activeConversation.length()
        while (i < len) {
            val msg = activeConversation.optJSONObject(i)
            if (msg == null) {
                i++
                continue
            }
            repaired.put(msg)
            val role = msg.optString("role")
            val toolCalls = if (role == "assistant") msg.optJSONArray("tool_calls") else null
            if (toolCalls != null && toolCalls.length() > 0) {
                val expectedIds = mutableListOf<String>()
                for (t in 0 until toolCalls.length()) {
                    val id = toolCalls.optJSONObject(t)?.optString("id").orEmpty()
                    if (id.isNotBlank()) expectedIds.add(id)
                }
                val foundIds = mutableSetOf<String>()
                var j = i + 1
                while (j < len) {
                    val next = activeConversation.optJSONObject(j)
                    if (next?.optString("role") == "tool") {
                        val tid = next.optString("tool_call_id")
                        if (tid.isNotBlank()) foundIds.add(tid)
                        repaired.put(next)
                        j++
                    } else {
                        break
                    }
                }
                for (missingId in expectedIds) {
                    if (missingId !in foundIds) {
                        repaired.put(
                            JSONObject()
                                .put("role", "tool")
                                .put("tool_call_id", missingId)
                                .put("content", "OK")
                        )
                    }
                }
                i = j
            } else {
                i++
            }
        }
        activeConversation = repaired
    }

    fun markProposalCancelled(proposalId: String) {
        updateProposalStatus(proposalId, ProposalCardStatus.CANCELLED)
        appendChat(ChatMessage(role = ChatRole.SYSTEM, text = "已取消本次变更，交换机配置零改动。你可以继续告诉我需要调整的地方。"))
        _phase.value = AiWorkflowPhase.Idle
    }

    suspend fun confirmAndExecuteProposal(
        proposal: ChangeProposal,
        editedCommands: List<String>,
        llmConfig: LlmConfig,
        onSpeak: (String) -> Unit = {}
    ) {
        val cleanCommands = editedCommands.map { it.trim() }.filter { it.isNotEmpty() }
        val safety = SafetyGuard.validateConfigCommands(cleanCommands)
        val device = sessionManager.deviceContext.value
        val deviceName = device.hostname.ifBlank { device.model }

        if (!safety.allowed) {
            auditLogger?.log(
                deviceName = deviceName,
                vendor = device.vendor.displayName,
                category = AuditCategory.SAFETY_BLOCK,
                summary = "二次校验拦截高危命令",
                detail = safety.reason
            )
            appendChat(
                ChatMessage(
                    role = ChatRole.ASSISTANT,
                    text = "🛡 二次校验拦截：${safety.reason}",
                    isBlocked = true,
                    blockedCommands = safety.blockedCommands
                )
            )
            _phase.value = AiWorkflowPhase.Blocked(
                title = "高危命令拦截",
                reason = safety.reason,
                blockedCommands = safety.blockedCommands
            )
            return
        }

        if (sessionManager.connectionState.value !is ConnectionState.Connected) {
            val message = "交换机串口已断开，变更命令未发送。重新连接并确认提示符后再试。"
            updateProposalStatus(proposal.id, ProposalCardStatus.CANCELLED)
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }
        commandPromptBlockMessage()?.let { message ->
            updateProposalStatus(proposal.id, ProposalCardStatus.CANCELLED)
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }

        if ((ConsoleIntent.remove(proposal.userUtterance) || cleanCommands.any { it.equals("authentication-mode none", true) }) &&
            device.vendor == com.switchconsole.ai.model.SwitchVendor.HUAWEI &&
            cleanCommands.map { it.lowercase() } != ConsoleIntent.plan) {
            stop("此操作只支持单独修改 Console 0，请移除其他命令并重新确认。")
            return
        }
        if (ConsoleIntent.remove(proposal.userUtterance)) {
            val check = sessionManager.executeCommand(ConsoleIntent.query)
            if (check.timedOut || check.cliError != null || check.detectedPrompt?.mode != PromptMode.USER_EXEC ||
                ConsoleOutput.consoleAuth(check.output) != "password") {
                stop("未核实 Console 0 处于密码认证的用户视图，已停止。请查看终端。")
                return
            }
        }
        updateProposalStatus(proposal.id, ProposalCardStatus.EXECUTING)

        // Normalize view before starting config commands: if switch is ALREADY inside [HUAWEI] / [H3C] / (config)#
        // and the proposal starts with `system-view` / `configure terminal`, exit to exec view first so `system-view` never errors!
        val firstCmdLower = cleanCommands.firstOrNull()?.lowercase().orEmpty()
        val startsWithEnterConfig = firstCmdLower in setOf("system-view", "sys", "configure terminal", "conf t", "config")
        if (startsWithEnterConfig && sessionManager.deviceContext.value.promptMode == com.switchconsole.ai.model.PromptMode.CONFIG) {
            val exitCmd = VendorAdapter.exitToExecCommand(device.vendor, com.switchconsole.ai.model.PromptMode.CONFIG)
                ?: if (firstCmdLower.startsWith("sys")) "return" else "end"
            sessionManager.appendLine("检测到当前已处于配置视图，先执行 `$exitCmd` 归位再下发...", TerminalLineType.SYSTEM)
            sessionManager.executeCommand(exitCmd, timeoutMs = 2500L, autoHandlePager = false)
        }

        var savedSnapshotId: String? = null
        if (!proposal.isRollback && proposal.rollbackCommands.isNotEmpty()) {
            val snap = PortSnapshot(
                vendor = device.vendor,
                deviceName = deviceName,
                interfaceName = proposal.targetInterface,
                previousConfig = proposal.currentPortConfig,
                rollbackCommands = proposal.rollbackCommands,
                appliedCommands = cleanCommands,
                userUtterance = proposal.userUtterance
            )
            snapshotRepository.saveSnapshot(snap)
            savedSnapshotId = snap.id
            sessionManager.appendLine(
                "已自动保存端口 ${proposal.targetInterface} 修改前快照，支持一键/语音回滚。",
                TerminalLineType.SYSTEM
            )
        }

        val executed = mutableListOf<String>()
        for ((idx, cmd) in cleanCommands.withIndex()) {
            commandPromptBlockMessage()?.let { message ->
                updateProposalStatus(
                    proposal.id,
                    if (executed.isEmpty()) ProposalCardStatus.CANCELLED else ProposalCardStatus.FAILED
                )
                sessionManager.appendLine("$message 后续命令已停止。", TerminalLineType.ERROR)
                appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
                _phase.value = AiWorkflowPhase.Error(message)
                return
            }
            _phase.value = AiWorkflowPhase.Executing(
                proposal = proposal,
                currentIndex = idx + 1,
                total = cleanCommands.size,
                currentCommand = cmd
            )
            if (cmd.equals("authentication-mode none", true) &&
                device.vendor == com.switchconsole.ai.model.SwitchVendor.HUAWEI &&
                !sessionManager.deviceContext.value.rawPrompt.endsWith("-ui-console0]", true)) {
                updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
                stop("未进入 Console 0 视图，已停止。请核对设备提示符。")
                return
            }
            var resp = sessionManager.executeCommand(cmd, timeoutMs = 4500L, autoHandlePager = true)
            var confirmTries = 0
            while (resp.cliError == null &&
                resp.detectedPrompt?.mode == com.switchconsole.ai.model.PromptMode.CONFIRM_PROMPT &&
                cmd.equals("authentication-mode none", true) &&
                resp.output.contains("authentication", true) &&
                confirmTries < 1
            ) {
                confirmTries++
                sessionManager.appendLine("检测到交换机交互确认提示 [Y/N]，已按用户确认自动发送 Y...", TerminalLineType.SYSTEM)
                resp = sessionManager.executeCommand("y", timeoutMs = 4500L, autoHandlePager = true)
            }
            if (resp.timedOut || !PromptDetector.isCommandReadyPrompt(resp.detectedPrompt)) {
                updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
                stop("第 ${idx + 1} 步没有返回命令提示符。后续命令已停止，请查看终端。")
                return
            }
            val errMsg = resp.cliError
            if (errMsg != null) {
                updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
                sessionManager.appendLine(
                    "【报错中止】命令 '$cmd' 执行失败: $errMsg（已立即停止后续命令）",
                    TerminalLineType.ERROR
                )
                auditLogger?.log(
                    deviceName = deviceName,
                    vendor = device.vendor.displayName,
                    category = AuditCategory.EXECUTION,
                    summary = "配置执行报错中止: $cmd",
                    detail = "已执行:\n${executed.joinToString("\n")}\n失败命令: $cmd\n设备回显:\n${ConsoleOutput.mask(resp.output)}"
                )

                VendorAdapter.exitToExecCommand(device.vendor, sessionManager.deviceContext.value.promptMode)?.let {
                    sessionManager.executeCommand(it, timeoutMs = 2500L, autoHandlePager = false)
                }

                if (llmConfig.isConfigured && !proposal.isRollback) {
                    _phase.value = AiWorkflowPhase.ErrorFixing(failedCommand = cmd, errorText = errMsg)
                    appendChat(
                        ChatMessage(
                            role = ChatRole.SYSTEM,
                            text = "⚠️ 执行 `$cmd` 时交换机报错：$errMsg。已立即中止后续下发，正在让 DeepSeek 分析原因并给出修正方案..."
                        )
                    )
                    onSpeak("命令执行报错，已中止后续下发，正在重新生成修正方案。")
                    requestSelfCorrection(
                        proposal = proposal,
                        executed = executed,
                        failedCommand = cmd,
                        rawSwitchOutput = resp.output,
                        llmConfig = llmConfig,
                        onSpeak = onSpeak
                    )
                } else {
                    appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = "命令 `$cmd` 执行报错：$errMsg，已立即中止。", isError = true))
                    _phase.value = AiWorkflowPhase.Error("命令 '$cmd' 执行报错：$errMsg，已立即中止后续下发。")
                }
                return
            }
            commandPromptBlockMessage()?.let { message ->
                updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
                sessionManager.appendLine("$message 后续命令已停止。", TerminalLineType.ERROR)
                appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
                _phase.value = AiWorkflowPhase.Error(message)
                return
            }
            executed.add(cmd)
        }

        commandPromptBlockMessage()?.let { message ->
            updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }
        if (sessionManager.connectionState.value !is ConnectionState.Connected) {
            val message = "交换机串口已断开，配置命令已下发但未完成核验。请重新连接后检查当前配置。"
            updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }
        VendorAdapter.exitToExecCommand(device.vendor, sessionManager.deviceContext.value.promptMode)?.let {
            sessionManager.executeCommand(it, timeoutMs = 2500L, autoHandlePager = false)
        }

        _phase.value = AiWorkflowPhase.Verifying(proposal.targetInterface)
        val verifyOutputs = StringBuilder()
        val verifyErrors = mutableListOf<String>()
        var verifiedPortConfig: String? = null
        val consoleChange = device.vendor == com.switchconsole.ai.model.SwitchVendor.HUAWEI &&
            executed.any { it.matches(Regex("""(?i)user-interface\s+con(?:sole)?\s*0""")) }
        val verifyCmds = if (consoleChange) listOf("display user-interface console 0")
            else VendorAdapter.verifyInterfaceCommands(device.vendor, proposal.targetInterface)
        for (vCmd in verifyCmds) {
            if (sessionManager.connectionState.value !is ConnectionState.Connected) {
                verifyErrors.add("串口已断开")
                break
            }
            commandPromptBlockMessage()?.let(verifyErrors::add)
            if (verifyErrors.isNotEmpty()) break
            val vr = sessionManager.executeCommand(vCmd, timeoutMs = 4500L, autoHandlePager = true)
            verifyOutputs.appendLine(">>> $vCmd")
            verifyOutputs.appendLine(vr.output)
            if (savedSnapshotId != null && verifiedPortConfig == null &&
                (vCmd.contains("current-configuration") || vCmd.contains("running-config"))) {
                verifiedPortConfig = ConsoleOutput.interfaceConfiguration(vr.output, proposal.targetInterface)
            }
            if (vr.cliError != null) {
                verifyErrors.add("$vCmd: ${vr.cliError}")
            } else if (vr.timedOut) {
                verifyErrors.add("$vCmd: 等待交换机回显超时")
            } else if (!PromptDetector.isCommandReadyPrompt(vr.detectedPrompt)) {
                verifyErrors.add("$vCmd: 未检测到可执行提示符，状态为 ${vr.detectedPrompt?.rawPrompt ?: "未知"}")
            }
        }

        val rawVerifyText = verifyOutputs.toString().trim()
        val auth = ConsoleOutput.consoleAuth(rawVerifyText)
        val removingAuth = executed.any { it.equals("undo authentication-mode", true) || it.equals("authentication-mode none", true) }
        if (consoleChange && removingAuth && auth != "none") {
            verifyErrors.add("Console 0 的认证配置仍存在，或回显中没有可核对的 Console 0 配置")
        }
        val verifyText = ConsoleOutput.mask(rawVerifyText)
        if (verifyErrors.isNotEmpty()) {
            val message = "配置命令已下发（${executed.size} 条），但核验失败，不能确认改动是否生效：${verifyErrors.joinToString("；")}。未报告成功，也未提供保存操作。"
            updateProposalStatus(proposal.id, ProposalCardStatus.FAILED)
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            auditLogger?.log(
                deviceName = deviceName,
                vendor = device.vendor.displayName,
                category = AuditCategory.EXECUTION,
                summary = "配置命令已下发，但核验失败",
                detail = "下发命令:\n${executed.joinToString("\n")}\n\n核验错误:\n${verifyErrors.joinToString("\n")}\n\n核验回显:\n${verifyText.take(1500)}"
            )
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }
        if (savedSnapshotId != null && verifiedPortConfig != null) {
            snapshotRepository.recordVerifiedConfig(savedSnapshotId, verifiedPortConfig)
        }
        val linkStatus = if (consoleChange) "Console 0 认证模式 " + (auth ?: "未识别") else extractPortStateSummary(verifyText)
        val summary = buildString {
            appendLine("${if (proposal.isRollback) "回滚" else "配置修改"}已成功执行（共 ${executed.size} 条命令）。")
            appendLine("目标端口：${proposal.targetInterface}")
            appendLine("核验状态：$linkStatus")
        }.trim()
        val spoken = "${proposal.targetInterface}${if (proposal.isRollback) "回滚" else "配置"}已完成，当前状态 $linkStatus，是否需要保存配置？"

        updateProposalStatus(proposal.id, ProposalCardStatus.EXECUTED)

        auditLogger?.log(
            deviceName = deviceName,
            vendor = device.vendor.displayName,
            category = if (proposal.isRollback) AuditCategory.ROLLBACK else AuditCategory.EXECUTION,
            summary = "执行成功并核验完成: ${proposal.targetInterface}",
            detail = "下发命令:\n${executed.joinToString("\n")}\n\n核验回显:\n${verifyText.take(1500)}"
        )

        val saveCmd = VendorAdapter.saveCommand(device.vendor)
        val execRes = ExecutionResult(
            success = true,
            executedCommands = executed,
            verificationOutput = verifyText,
            summary = summary,
            spokenSummary = spoken,
            snapshotId = savedSnapshotId
        )

        appendChat(
            ChatMessage(
                role = ChatRole.ASSISTANT,
                text = summary,
                executionResult = execRes,
                saveCommand = saveCmd
            )
        )

        _phase.value = AiWorkflowPhase.ExecutionCompleted(
            result = execRes,
            saveCommand = saveCmd
        )
        onSpeak(spoken)
    }

    suspend fun executeSaveConfiguration(saveCommand: String, messageId: String? = null, onSpeak: (String) -> Unit = {}) {
        val device = sessionManager.deviceContext.value
        if (sessionManager.connectionState.value !is ConnectionState.Connected) {
            val message = "交换机串口已断开，未发送保存命令。重新连接并确认提示符后再试。"
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }
        commandPromptBlockMessage()?.let { message ->
            appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = message, isError = true))
            _phase.value = AiWorkflowPhase.Error(message)
            return
        }
        VendorAdapter.exitToExecCommand(device.vendor, device.promptMode)?.let {
            sessionManager.executeCommand(it, timeoutMs = 2500L, autoHandlePager = false)
        }
        var usedCmd = saveCommand
        var resp = sessionManager.executeCommand(saveCommand, timeoutMs = 8000L, autoHandlePager = false)
        if (resp.cliError != null && PromptDetector.isCommandReadyPrompt(resp.detectedPrompt) && saveCommand.equals("save force", ignoreCase = true)) {
            usedCmd = "save"
            resp = sessionManager.executeCommand("save", timeoutMs = 8000L, autoHandlePager = false)
        }
        if (resp.cliError == null && !resp.timedOut && resp.detectedPrompt?.mode == PromptMode.CONFIRM_PROMPT &&
            resp.output.contains("save", true)) {
            resp = sessionManager.executeCommand("y", timeoutMs = 12000L, autoHandlePager = false)
        }
        if (resp.detectedPrompt?.rawPrompt?.endsWith("[vrpcfg.zip]:", true) == true) {
            resp = sessionManager.executeCommand("", timeoutMs = 15000L, autoHandlePager = false)
        }
        val saved = Regex("(?i)saved? successfully|successfully saved|save.*succeed|default configuration.*success|\\[OK]").containsMatchIn(resp.output)
        if (!saved || resp.timedOut || resp.cliError != null || !PromptDetector.isCommandReadyPrompt(resp.detectedPrompt)) {
            stop("没有收到保存成功的回显，请检查终端。")
            return
        }
        if (messageId != null) {
            _chatMessages.update { list ->
                list.map { if (it.id == messageId) it.copy(isSaved = true) else it }
            }
        }
        appendChat(ChatMessage(role = ChatRole.SYSTEM, text = "✅ 已执行保存配置（$usedCmd）。"))
        auditLogger?.log(
            deviceName = device.hostname.ifBlank { device.model },
            vendor = device.vendor.displayName,
            category = AuditCategory.EXECUTION,
            summary = "已执行保存配置: $usedCmd"
        )
        onSpeak("交换机配置已保存。")
        _phase.value = AiWorkflowPhase.Idle
    }

    private suspend fun requestSelfCorrection(
        proposal: ChangeProposal,
        executed: List<String>,
        failedCommand: String,
        rawSwitchOutput: String,
        llmConfig: LlmConfig,
        onSpeak: (String) -> Unit
    ) {
        val feedbackPrompt = buildString {
            appendLine("刚才人工确认并逐行下发你生成的命令时发生报错，系统已立即中止后续下发并退回视图。")
            appendLine("已成功执行的命令：${executed.ifEmpty { listOf("无") }.joinToString(" ; ")}")
            appendLine("报错的命令：$failedCommand")
            appendLine("交换机原始报错回显：")
            appendLine(ConsoleOutput.mask(rawSwitchOutput).take(1000))
            appendLine()
            appendLine("请分析报错原因（例如华为/华三 Trunk 转 Access 需先 undo port trunk allow-pass/permit vlan；Console 恢复默认不等同免密，若设备拒绝免认证请停止并说明原因；VLAN 未创建等）。不要反复试探无法在用户视图执行的子视图命令，请直接调用 `propose_config_change` 给出修正后的完整命令方案（或若设备固件策略禁止该操作，直接中文说明原因）。")
        }
        activeConversation.put(
            JSONObject()
                .put("role", "user")
                .put("content", feedbackPrompt)
        )
        runReActLoop(
            utterance = proposal.userUtterance,
            llmConfig = llmConfig,
            onSpeak = onSpeak,
            isCorrection = true,
            previousError = "命令 `$failedCommand` 报错：${ConsoleOutput.mask(rawSwitchOutput).let { safeOutput -> safeOutput.lines().firstOrNull { it.contains("Error", true) || it.contains("%") } ?: safeOutput.take(160) }}"
        )
    }

    private fun stop(reason: String) {
        appendChat(ChatMessage(role = ChatRole.ASSISTANT, text = reason, isError = true))
        _phase.value = AiWorkflowPhase.Error(reason)
    }

    private fun appendChat(msg: ChatMessage) {
        _chatMessages.update { (it + msg).takeLast(200) }
    }

    private fun updateProposalStatus(proposalId: String, status: ProposalCardStatus) {
        _chatMessages.update { list ->
            list.map { msg ->
                if (msg.proposal?.id == proposalId) msg.copy(proposalStatus = status) else msg
            }
        }
    }

    private fun extractPortStateSummary(verifyText: String): String {
        val upMatch = Regex("current state\\s*:\\s*(UP|DOWN)", RegexOption.IGNORE_CASE).find(verifyText)
        val linkType = Regex("(port link-type|switchport mode)\\s+(access|trunk|hybrid)", RegexOption.IGNORE_CASE).find(verifyText)
        val vlan = Regex("(port default vlan|port access vlan|switchport access vlan|pvid)\\s+(\\d+)", RegexOption.IGNORE_CASE).find(verifyText)
        return buildString {
            append(upMatch?.groupValues?.get(1)?.uppercase() ?: "已更新")
            linkType?.groupValues?.get(2)?.let { append(" / 模式:$it") }
            vlan?.groupValues?.get(2)?.let { append(" / VLAN $it") }
        }
    }

    private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) list.add(s)
        }
        return list
    }
}
