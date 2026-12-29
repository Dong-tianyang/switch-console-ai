package com.switchconsole.ai.ai

import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.AuditCategory
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ExecutionResult
import com.switchconsole.ai.model.LldpAnalysis
import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.PortSnapshot
import com.switchconsole.ai.model.ReconTraceStep
import com.switchconsole.ai.model.TerminalLineType
import com.switchconsole.ai.safety.SafetyGuard
import com.switchconsole.ai.serial.ConsoleSessionManager
import com.switchconsole.ai.serial.VendorAdapter
import com.switchconsole.ai.storage.AuditLogRepository
import com.switchconsole.ai.storage.SnapshotRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * ReAct “先侦察后生成”核心调度引擎：
 * 1. 语音/文本意图入口 -> 高危意图硬拦截 + 语音回滚识别
 * 2. 多轮只读侦察（run_readonly_command 受白名单约束）
 * 3. 只读查询直接返回 + TTS 播报；配置修改生成确认卡片
 * 4. 确认执行：写前自动快照 -> 逐行下发 -> 报错即刻中止 + 自动交回 AI 纠错再确认 -> 成功后自动核验 + 提示保存
 */
class AiOrchestrator(
    private val sessionManager: ConsoleSessionManager,
    private val llmClient: LlmClient,
    private val snapshotRepository: SnapshotRepository,
    private val auditLogger: AuditLogRepository? = null
) {
    private val _phase = MutableStateFlow<AiWorkflowPhase>(AiWorkflowPhase.Idle)
    val phase: StateFlow<AiWorkflowPhase> = _phase.asStateFlow()

    private var activeConversation: JSONArray = JSONArray()
    private var collectedLldpOutputs = StringBuilder()
    private var lastReconSteps = mutableListOf<ReconTraceStep>()

    fun resetToIdle() {
        _phase.value = AiWorkflowPhase.Idle
    }

    fun setListeningState(partialText: String, rmsDb: Float) {
        _phase.value = AiWorkflowPhase.Listening(partialText = partialText, rmsDb = rmsDb)
    }

    /**
     * 处理一条自然语言指令（语音识别结果或手动输入的自然语言）。
     */
    suspend fun processUserInstruction(
        utterance: String,
        llmConfig: LlmConfig,
        onSpeak: (String) -> Unit = {}
    ) {
        val text = utterance.trim()
        if (text.isEmpty()) {
            _phase.value = AiWorkflowPhase.Idle
            return
        }

        val device = sessionManager.deviceContext.value
        val deviceName = device.hostname.ifBlank { device.model }
        sessionManager.appendLine("语音指令: $text", TerminalLineType.AI)
        auditLogger?.log(
            deviceName = deviceName,
            vendor = device.vendor.displayName,
            category = AuditCategory.VOICE_INPUT,
            summary = "收到指令: $text"
        )

        // 1. Check rollback trigger by voice ("撤销" / "回滚")
        if (isRollbackIntent(text)) {
            triggerLatestSnapshotRollback(text)
            return
        }

        // 2. Hardcoded voice safety pre-check (cannot be bypassed by LLM)
        val intentSafety = SafetyGuard.checkVoiceIntent(text)
        if (!intentSafety.allowed) {
            auditLogger?.log(
                deviceName = deviceName,
                vendor = device.vendor.displayName,
                category = AuditCategory.SAFETY_BLOCK,
                summary = intentSafety.reason,
                detail = text
            )
            sessionManager.appendLine("【安全拦截】${intentSafety.reason}", TerminalLineType.ERROR)
            _phase.value = AiWorkflowPhase.Blocked(
                title = "高危操作已拦截",
                reason = intentSafety.reason,
                blockedCommands = intentSafety.blockedCommands
            )
            onSpeak("该操作属于高危操作，已被安全规则拦截。")
            return
        }

        if (!llmConfig.isConfigured) {
            _phase.value = AiWorkflowPhase.Error(
                "尚未配置大模型 API Key。请前往「设置」填写 OpenAI 兼容接口地址与 Key；弱网/无网时可直接使用下方串口终端手动输入命令。"
            )
            return
        }

        // 3. Start ReAct Recon Loop
        collectedLldpOutputs.clear()
        lastReconSteps.clear()
        activeConversation = JSONArray().apply {
            put(
                JSONObject()
                    .put("role", "system")
                    .put("content", AiPrompts.buildSystemPrompt(device, llmConfig.extraSystemHint))
            )
            put(
                JSONObject()
                    .put("role", "user")
                    .put("content", "工程师语音指令：$text\n请严格遵循“先侦察后生成”原则，使用工具完成查询或生成变更提案。")
            )
        }

        runReActLoop(utterance = text, llmConfig = llmConfig, onSpeak = onSpeak, isCorrection = false, previousError = null)
    }

    /**
     * 触发指定快照（或最近一次快照）的回滚确认卡片。
     */
    fun triggerSnapshotRollback(snapshot: PortSnapshot, triggerReason: String = "一键回滚端口配置") {
        val device = sessionManager.deviceContext.value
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
        _phase.value = AiWorkflowPhase.ProposingChange(proposal = proposal)
    }

    private fun triggerLatestSnapshotRollback(utterance: String) {
        val latest = snapshotRepository.latestSnapshot()
        if (latest == null) {
            _phase.value = AiWorkflowPhase.Error("本地暂无可回滚的端口配置快照。")
            return
        }
        triggerSnapshotRollback(latest, triggerReason = "语音回滚：$utterance")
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
        val tools = AiPrompts.buildToolsSchema()
        val device = sessionManager.deviceContext.value
        val deviceName = device.hostname.ifBlank { device.model }
        val maxTurns = 8

        for (turn in 1..maxTurns) {
            _phase.value = AiWorkflowPhase.ReconRunning(
                utterance = utterance,
                statusText = if (isCorrection) "AI 正在分析报错并生成修正方案..." else "AI 正在思考与侦察现网（第 $turn 轮）...",
                steps = lastReconSteps.toList()
            )

            val respResult = llmClient.chatWithTools(llmConfig, activeConversation, tools)
            if (respResult.isFailure) {
                val errMsg = respResult.exceptionOrNull()?.message ?: "AI 调用失败"
                sessionManager.appendLine("AI 调用失败: $errMsg", TerminalLineType.ERROR)
                _phase.value = AiWorkflowPhase.Error(errMsg)
                return
            }

            val assistantResp = respResult.getOrThrow()
            activeConversation.put(assistantResp.rawMessageJson)

            if (assistantResp.toolCalls.isEmpty()) {
                // Model responded with plain text -> show as readonly result
                val summary = assistantResp.content.ifBlank { "AI 未返回可执行方案。" }
                _phase.value = AiWorkflowPhase.ReadonlyResult(
                    utterance = utterance,
                    summary = summary,
                    spokenSummary = summary.take(90),
                    details = "",
                    reconSteps = lastReconSteps.toList()
                )
                onSpeak(summary.take(90))
                return
            }

            // Process tool calls sequentially
            for (call in assistantResp.toolCalls) {
                when (call.name) {
                    "run_readonly_command" -> {
                        val cmd = call.argumentsJson.optString("command", "").trim()
                        val purpose = call.argumentsJson.optString("purpose", "侦察现网信息")

                        val safety = SafetyGuard.validateReadOnlyCommand(cmd)
                        val toolOutput: String
                        if (!safety.allowed) {
                            toolOutput = "BLOCKED BY SAFETY GUARD: ${safety.reason}"
                            lastReconSteps.add(ReconTraceStep(cmd, toolOutput, isError = true))
                            auditLogger?.log(
                                deviceName = deviceName,
                                vendor = device.vendor.displayName,
                                category = AuditCategory.SAFETY_BLOCK,
                                summary = "拦截 AI 非只读侦察命令: $cmd",
                                detail = safety.reason
                            )
                        } else {
                            _phase.value = AiWorkflowPhase.ReconRunning(
                                utterance = utterance,
                                statusText = "侦察中：$purpose ($cmd)",
                                steps = lastReconSteps.toList()
                            )
                            val cmdResp = sessionManager.executeCommand(cmd, timeoutMs = 5000L, autoHandlePager = true)
                            toolOutput = cmdResp.output.ifBlank { "(无回显)" }.take(3500)
                            if (cmd.contains("lldp", ignoreCase = true) || cmd.contains("cdp", ignoreCase = true)) {
                                collectedLldpOutputs.appendLine(toolOutput)
                            }
                            lastReconSteps.add(
                                ReconTraceStep(
                                    command = cmd,
                                    outputPreview = toolOutput.lines().take(3).joinToString(" | ").take(140),
                                    isError = cmdResp.cliError != null
                                )
                            )
                            auditLogger?.log(
                                deviceName = deviceName,
                                vendor = device.vendor.displayName,
                                category = AuditCategory.AI_RECON,
                                summary = "只读侦察: $cmd ($purpose)",
                                detail = toolOutput.take(1200)
                            )
                        }

                        activeConversation.put(
                            JSONObject()
                                .put("role", "tool")
                                .put("tool_call_id", call.id)
                                .put("content", toolOutput)
                        )
                    }

                    "answer_readonly_query" -> {
                        val summary = call.argumentsJson.optString("summary", "查询完成")
                        val spoken = call.argumentsJson.optString("spoken_summary", summary.take(80))
                        val details = call.argumentsJson.optString("details", "")
                        auditLogger?.log(
                            deviceName = deviceName,
                            vendor = device.vendor.displayName,
                            category = AuditCategory.AI_RECON,
                            summary = "只读查询结论: ${summary.take(120)}",
                            detail = "$summary\n$details"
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
                        val targetIntf = call.argumentsJson.optString("target_interface", "目标端口")
                        val currentCfg = call.argumentsJson.optString("current_port_config", "（未采集到当前配置）")
                        val lldpHint = call.argumentsJson.optString("lldp_warning", "")
                        val rationale = call.argumentsJson.optString("rationale", "")
                        val commands = jsonArrayToStrings(call.argumentsJson.optJSONArray("commands"))
                        val rollback = jsonArrayToStrings(call.argumentsJson.optJSONArray("rollback_commands"))

                        // Mandatory hardcoded high-risk blacklist validation
                        val cfgSafety = SafetyGuard.validateConfigCommands(commands)
                        if (!cfgSafety.allowed) {
                            auditLogger?.log(
                                deviceName = deviceName,
                                vendor = device.vendor.displayName,
                                category = AuditCategory.SAFETY_BLOCK,
                                summary = "拦截 AI 生成的高危配置命令",
                                detail = "${cfgSafety.reason}\n命令:\n${commands.joinToString("\n")}"
                            )
                            _phase.value = AiWorkflowPhase.Blocked(
                                title = "高危配置命令已拦截",
                                reason = cfgSafety.reason,
                                blockedCommands = cfgSafety.blockedCommands
                            )
                            onSpeak("AI 生成的方案包含高危命令，已被本地安全策略拦截。")
                            return
                        }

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

                        _phase.value = AiWorkflowPhase.ProposingChange(
                            proposal = proposal,
                            reconSteps = lastReconSteps.toList()
                        )
                        if (lldpAnalysis.level == LldpRiskLevel.CRITICAL) {
                            onSpeak("警告，目标端口检测到上联级联设备，请务必在确认卡片中核对后再执行。")
                        } else {
                            onSpeak("已生成 $targetIntf 的配置修改方案，请在屏幕上确认后执行。")
                        }
                        return
                    }
                }
            }
        }

        _phase.value = AiWorkflowPhase.Error("AI 侦察轮次已达上限，请尝试更明确地描述端口号与目标 VLAN。")
    }

    /**
     * 人工点击【确认执行】后逐行下发配置：
     * - 二次校验用户可能编辑过的命令
     * - 执行前自动保存本地端口快照
     * - 逐行监测报错关键字，报错立即中止并自动交回 AI 纠错再弹窗确认
     * - 成功后自动复查端口配置和物理 UP/DOWN 状态，播报结果并询问是否保存
     */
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
            _phase.value = AiWorkflowPhase.Blocked(
                title = "高危命令拦截",
                reason = safety.reason,
                blockedCommands = safety.blockedCommands
            )
            return
        }

        // Save pre-change snapshot before touching switch config (unless this itself is a rollback)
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
            _phase.value = AiWorkflowPhase.Executing(
                proposal = proposal,
                currentIndex = idx + 1,
                total = cleanCommands.size,
                currentCommand = cmd
            )
            val resp = sessionManager.executeCommand(cmd, timeoutMs = 4500L, autoHandlePager = true)
            if (resp.cliError != null) {
                val errMsg = resp.cliError
                sessionManager.appendLine(
                    "【报错中止】命令 '$cmd' 执行失败: $errMsg（已立即停止后续命令）",
                    TerminalLineType.ERROR
                )
                auditLogger?.log(
                    deviceName = deviceName,
                    vendor = device.vendor.displayName,
                    category = AuditCategory.EXECUTION,
                    summary = "配置执行报错中止: $cmd",
                    detail = "已执行:\n${executed.joinToString("\n")}\n失败命令: $cmd\n设备回显:\n${resp.output}"
                )

                // Return to exec view safely before AI diagnoses and retries
                VendorAdapter.exitToExecCommand(device.vendor, sessionManager.deviceContext.value.promptMode)?.let {
                    sessionManager.executeCommand(it, timeoutMs = 2500L, autoHandlePager = false)
                }

                // Trigger AI self-correction if LLM is configured
                if (llmConfig.isConfigured && !proposal.isRollback) {
                    _phase.value = AiWorkflowPhase.ErrorFixing(failedCommand = cmd, errorText = errMsg)
                    onSpeak("命令执行报错，已中止后续下发，正在由 AI 分析并生成修正方案。")
                    requestSelfCorrection(
                        proposal = proposal,
                        executed = executed,
                        failedCommand = cmd,
                        rawSwitchOutput = resp.output,
                        llmConfig = llmConfig,
                        onSpeak = onSpeak
                    )
                } else {
                    _phase.value = AiWorkflowPhase.Error("命令 '$cmd' 执行报错：$errMsg，已立即中止后续下发。")
                }
                return
            }
            executed.add(cmd)
        }

        // All commands succeeded! Ensure we are out of config mode, then run post-execution verification.
        VendorAdapter.exitToExecCommand(device.vendor, sessionManager.deviceContext.value.promptMode)?.let {
            sessionManager.executeCommand(it, timeoutMs = 2500L, autoHandlePager = false)
        }

        _phase.value = AiWorkflowPhase.Verifying(proposal.targetInterface)
        val verifyOutputs = StringBuilder()
        val verifyCmds = VendorAdapter.verifyInterfaceCommands(device.vendor, proposal.targetInterface)
        for (vCmd in verifyCmds) {
            val vr = sessionManager.executeCommand(vCmd, timeoutMs = 4500L, autoHandlePager = true)
            verifyOutputs.appendLine(">>> $vCmd")
            verifyOutputs.appendLine(vr.output)
        }

        val verifyText = verifyOutputs.toString().trim()
        val linkStatus = extractPortStateSummary(verifyText)
        val summary = buildString {
            appendLine("${if (proposal.isRollback) "回滚" else "配置修改"}已成功执行（共 ${executed.size} 条命令）。")
            appendLine("目标端口：${proposal.targetInterface}")
            appendLine("核验状态：$linkStatus")
        }.trim()
        val spoken = "${proposal.targetInterface}${if (proposal.isRollback) "回滚" else "配置"}已完成，当前端口状态 $linkStatus，是否需要保存配置？"

        auditLogger?.log(
            deviceName = deviceName,
            vendor = device.vendor.displayName,
            category = if (proposal.isRollback) AuditCategory.ROLLBACK else AuditCategory.EXECUTION,
            summary = "执行成功并核验完成: ${proposal.targetInterface}",
            detail = "下发命令:\n${executed.joinToString("\n")}\n\n核验回显:\n${verifyText.take(1500)}"
        )

        val saveCmd = VendorAdapter.saveCommand(device.vendor)
        _phase.value = AiWorkflowPhase.ExecutionCompleted(
            result = ExecutionResult(
                success = true,
                executedCommands = executed,
                verificationOutput = verifyText,
                summary = summary,
                spokenSummary = spoken,
                snapshotId = savedSnapshotId
            ),
            saveCommand = saveCmd
        )
        onSpeak(spoken)
    }

    /**
     * 执行保存配置命令（save / write memory），若遇到 [Y/N] 确认则自动回复 Y。
     */
    suspend fun executeSaveConfiguration(saveCommand: String, onSpeak: (String) -> Unit = {}) {
        val device = sessionManager.deviceContext.value
        val resp = sessionManager.executeCommand(saveCommand, timeoutMs = 8000L, autoHandlePager = false)
        if (resp.output.contains("[Y/N]", ignoreCase = true) || resp.output.contains("(y/n)", ignoreCase = true)) {
            sessionManager.executeCommand("y", timeoutMs = 8000L, autoHandlePager = false)
        }
        sessionManager.appendLine("配置保存命令 ($saveCommand) 已执行完成。", TerminalLineType.AI)
        auditLogger?.log(
            deviceName = device.hostname.ifBlank { device.model },
            vendor = device.vendor.displayName,
            category = AuditCategory.EXECUTION,
            summary = "已执行保存配置: $saveCommand"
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
            appendLine(rawSwitchOutput.take(1000))
            appendLine()
            appendLine("请你分析报错原因（例如华为/华三 Trunk 转 Access 需先 undo port trunk allow-pass/permit vlan，或 VLAN 未创建，或语法差异），必要时可先执行 `run_readonly_command` 探测现状或发 `?` 查帮助，然后调用 `propose_config_change` 给出修正后的完整命令方案重新请求用户确认。")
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
            previousError = "命令 `$failedCommand` 报错：${rawSwitchOutput.lines().firstOrNull { it.contains("Error", true) || it.contains("%") } ?: rawSwitchOutput.take(160)}"
        )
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
