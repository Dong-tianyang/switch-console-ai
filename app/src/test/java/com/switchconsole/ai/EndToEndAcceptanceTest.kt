package com.switchconsole.ai

import com.switchconsole.ai.ai.AiOrchestrator
import com.switchconsole.ai.ai.LlmAssistantResponse
import com.switchconsole.ai.ai.LlmClient
import com.switchconsole.ai.ai.LlmToolCall
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.ConnectionType
import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.MockSwitchProfile
import com.switchconsole.ai.model.SwitchVendor
import com.switchconsole.ai.serial.ConsoleSessionManager
import com.switchconsole.ai.transport.ConsoleTransport
import com.switchconsole.ai.storage.SnapshotRepository
import com.switchconsole.ai.transport.MockSwitchTransport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 端到端验收测试（覆盖 PRD 第五节全部 4 个典型验收用例）：
 * - 用例 1：多品牌识别（中兴 V3 / 华为）+ 先侦察后生成 + 确认下发 + 核验
 * - 用例 2：华为 Trunk 口转 Access 冲突报错立即中止 + AI 自动纠错再确认完成切换
 * - 用例 3：防误操作（LLDP 上联告警 + 取消零改动 + 语音“重启交换机”硬拦截）
 * - 用例 4：只读查询免确认直接返回摘要并播报
 */
class EndToEndAcceptanceTest {

    private val testConfig = LlmConfig(
        baseUrl = "https://mock.local/v1",
        apiKey = "sk-test",
        model = "mock-model"
    )

    private class ScriptedLlmClient(
        private val queue: ArrayDeque<LlmAssistantResponse>
    ) : LlmClient {
        override suspend fun chatWithTools(
            config: LlmConfig,
            messages: JSONArray,
            tools: JSONArray
        ): Result<LlmAssistantResponse> {
            // Enforce strict OpenAI / DeepSeek protocol: every assistant tool_calls MUST be followed by matching role=tool messages
            for (i in 0 until messages.length()) {
                val msg = messages.getJSONObject(i)
                val calls = if (msg.optString("role") == "assistant") msg.optJSONArray("tool_calls") else null
                if (calls != null && calls.length() > 0) {
                    val expected = (0 until calls.length()).map { calls.getJSONObject(it).getString("id") }.toSet()
                    val actual = mutableSetOf<String>()
                    var j = i + 1
                    while (j < messages.length() && messages.getJSONObject(j).optString("role") == "tool") {
                        actual.add(messages.getJSONObject(j).getString("tool_call_id"))
                        j++
                    }
                    if (!actual.containsAll(expected)) {
                        return Result.failure(
                            IllegalStateException("HTTP 400: insufficient tool messages following tool_calls message (expected=$expected actual=$actual)")
                        )
                    }
                }
            }
            val next = queue.removeFirstOrNull()
                ?: return Result.failure(IllegalStateException("No more scripted LLM responses"))
            return Result.success(next)
        }

        override suspend fun testConnection(config: LlmConfig): Result<String> = Result.success("OK")
    }

    private class PasswordPromptTransport : ConsoleTransport {
        private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
        val writes = mutableListOf<String>()

        override val state = _state.asStateFlow()
        override val incomingBytes = _incoming.asSharedFlow()

        override suspend fun connect(baudRate: Int): Result<Unit> {
            _state.value = ConnectionState.Connected(
                type = ConnectionType.USB_SERIAL,
                label = "测试串口",
                detail = "等待登录密码",
                baudRate = baudRate
            )
            return Result.success(Unit)
        }

        override suspend fun disconnect() {
            _state.value = ConnectionState.Disconnected
        }

        override suspend fun write(data: ByteArray): Result<Unit> {
            writes.add(String(data, Charsets.UTF_8))
            if (String(data, Charsets.UTF_8).contains("\r\n")) {
                _incoming.emit("Password:".toByteArray(Charsets.UTF_8))
            }
            return Result.success(Unit)
        }

        override suspend fun setBaudRate(baudRate: Int): Result<Unit> = Result.success(Unit)
    }

    private fun toolResponse(callId: String, name: String, args: JSONObject): LlmAssistantResponse {
        val rawMsg = JSONObject().apply {
            put("role", "assistant")
            put("content", "")
            put(
                "tool_calls",
                JSONArray().put(
                    JSONObject()
                        .put("id", callId)
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject().put("name", name).put("arguments", args.toString())
                        )
                )
            )
        }
        return LlmAssistantResponse(
            content = "",
            toolCalls = listOf(LlmToolCall(callId, name, args)),
            rawMessageJson = rawMsg
        )
    }

    @Test
    fun acceptanceCase2_huaweiTrunkToAccessConflictAutoSelfCorrection() = runBlocking {
        val snapFile = File.createTempFile("snaps_case2", ".json").apply { deleteOnExit() }
        val session = ConsoleSessionManager()
        val transport = MockSwitchTransport(MockSwitchProfile.HUAWEI_VRP)
        session.connect(transport, baudRate = 9600, autoProbeBaud = false)

        assertEquals(SwitchVendor.HUAWEI, session.deviceContext.value.vendor)
        assertTrue(session.deviceContext.value.pagingDisabled)

        // Scripted LLM:
        // 1) Recon interface brief
        // 2) Propose naive commands WITHOUT cleaning trunk VLANs (triggers Huawei conflict error!)
        // 3) On error self-correction, propose cleaned commands + create VLAN 20
        val llm = ScriptedLlmClient(
            ArrayDeque(
                listOf(
                    toolResponse(
                        "c1",
                        "run_readonly_command",
                        JSONObject().put("command", "display interface brief").put("purpose", "查真实接口全称")
                    ),
                    toolResponse(
                        "c2",
                        "propose_config_change",
                        JSONObject()
                            .put("target_interface", "GigabitEthernet0/0/1")
                            .put("current_port_config", "port link-type trunk\nport trunk allow-pass vlan 10 30")
                            .put("lldp_warning", "")
                            .put(
                                "commands",
                                JSONArray(
                                    listOf(
                                        "system-view",
                                        "interface GigabitEthernet0/0/1",
                                        "port link-type access",
                                        "port default vlan 20",
                                        "return"
                                    )
                                )
                            )
                            .put(
                                "rollback_commands",
                                JSONArray(
                                    listOf(
                                        "system-view",
                                        "interface GigabitEthernet0/0/1",
                                        "port link-type trunk",
                                        "port trunk allow-pass vlan 10 30",
                                        "return"
                                    )
                                )
                            )
                            .put("rationale", "初次生成方案")
                    ),
                    toolResponse(
                        "c3",
                        "propose_config_change",
                        JSONObject()
                            .put("target_interface", "GigabitEthernet0/0/1")
                            .put("current_port_config", "port link-type trunk\nport trunk allow-pass vlan 10 30")
                            .put("lldp_warning", "")
                            .put(
                                "commands",
                                JSONArray(
                                    listOf(
                                        "system-view",
                                        "vlan 20",
                                        "quit",
                                        "interface GigabitEthernet0/0/1",
                                        "undo port trunk allow-pass vlan all",
                                        "port link-type access",
                                        "port default vlan 20",
                                        "return"
                                    )
                                )
                            )
                            .put(
                                "rollback_commands",
                                JSONArray(
                                    listOf(
                                        "system-view",
                                        "interface GigabitEthernet0/0/1",
                                        "undo port default vlan",
                                        "port link-type trunk",
                                        "port trunk allow-pass vlan 10 30",
                                        "return"
                                    )
                                )
                            )
                            .put("rationale", "捕获华为 Trunk 冲突报错，已补充创建 VLAN 20 与清理原 Trunk 放行配置")
                    )
                )
            )
        )

        val snapshotRepo = SnapshotRepository(snapFile)
        val orchestrator = AiOrchestrator(session, llm, snapshotRepo)

        orchestrator.processUserInstruction("将 1/0/1 端口改成 access，vlan 20", testConfig)
        val firstProposalPhase = orchestrator.phase.value
        assertTrue("Expected ProposingChange, got $firstProposalPhase", firstProposalPhase is AiWorkflowPhase.ProposingChange)
        val p1 = (firstProposalPhase as AiWorkflowPhase.ProposingChange).proposal

        // Confirm naive proposal -> MockSwitch throws Huawei conflict error -> Orchestrator aborts and asks LLM to self-correct!
        orchestrator.confirmAndExecuteProposal(p1, p1.commands, testConfig)
        val fixedPhase = orchestrator.phase.value
        assertTrue("Expected corrected ProposingChange, got $fixedPhase", fixedPhase is AiWorkflowPhase.ProposingChange)
        val p2 = (fixedPhase as AiWorkflowPhase.ProposingChange).proposal
        assertTrue(p2.isCorrection)

        // Confirm corrected proposal -> Succeeds & auto-verifies!
        orchestrator.confirmAndExecuteProposal(p2, p2.commands, testConfig)
        val donePhase = orchestrator.phase.value
        assertTrue("Expected ExecutionCompleted, got $donePhase", donePhase is AiWorkflowPhase.ExecutionCompleted)
        val result = (donePhase as AiWorkflowPhase.ExecutionCompleted).result
        assertTrue(result.verificationOutput.contains("port link-type access"))
        assertTrue(result.verificationOutput.contains("port default vlan 20"))
        val snapshot = checkNotNull(snapshotRepo.latestSnapshot())
        assertTrue(snapshot.verifiedConfig.orEmpty().contains("port default vlan 20"))

        orchestrator.triggerSnapshotRollback(snapshot)
        val rollback = (orchestrator.phase.value as AiWorkflowPhase.ProposingChange).proposal
        orchestrator.confirmAndExecuteProposal(rollback, rollback.commands, testConfig)
        val rolledBack = orchestrator.phase.value as AiWorkflowPhase.ExecutionCompleted
        assertTrue(rolledBack.result.verificationOutput.contains("port link-type trunk"))
        assertTrue(rolledBack.result.verificationOutput, rolledBack.result.verificationOutput.contains("port trunk allow-pass vlan 10 30"))
        orchestrator.executeSaveConfiguration(rolledBack.saveCommand)
        assertTrue(orchestrator.chatMessages.value.any { it.text.contains("已执行保存配置") })

        session.disconnect()
    }

    @Test
    fun acceptanceCase1_zteV3ReconAndExecution() = runBlocking {
        val snapFile = File.createTempFile("snaps_zte3", ".json").apply { deleteOnExit() }
        val session = ConsoleSessionManager()
        session.connect(MockSwitchTransport(MockSwitchProfile.ZTE_V3), baudRate = 9600, autoProbeBaud = false)
        assertEquals(SwitchVendor.ZTE_V3, session.deviceContext.value.vendor)

        val llm = ScriptedLlmClient(
            ArrayDeque(
                listOf(
                    toolResponse(
                        "z1",
                        "run_readonly_command",
                        JSONObject().put("command", "show interface brief").put("purpose", "确认中兴 V3 接口名")
                    ),
                    toolResponse(
                        "z2",
                        "propose_config_change",
                        JSONObject()
                            .put("target_interface", "gei-0/1/1/1")
                            .put("current_port_config", "switchport mode trunk")
                            .put("lldp_warning", "")
                            .put(
                                "commands",
                                JSONArray(
                                    listOf(
                                        "configure terminal",
                                        "vlan 20",
                                        "exit",
                                        "switchvlan-configuration",
                                        "interface gei-0/1/1/1",
                                        "switchport mode access",
                                        "switchport access vlan 20",
                                        "end"
                                    )
                                )
                            )
                            .put("rollback_commands", JSONArray(listOf("configure terminal", "switchvlan-configuration", "interface gei-0/1/1/1", "switchport mode trunk", "end")))
                            .put("rationale", "适配中兴 ZXR10 V3 switchvlan-configuration 语法")
                    )
                )
            )
        )

        val orchestrator = AiOrchestrator(session, llm, SnapshotRepository(snapFile))
        orchestrator.processUserInstruction("把 1 口改成 access vlan 20", testConfig)
        val prop = (orchestrator.phase.value as AiWorkflowPhase.ProposingChange).proposal
        orchestrator.confirmAndExecuteProposal(prop, prop.commands, testConfig)

        val done = orchestrator.phase.value as AiWorkflowPhase.ExecutionCompleted
        assertTrue(done.result.verificationOutput.contains("switchport mode access"))
        assertTrue(done.result.verificationOutput.contains("switchport access vlan 20"))
        session.disconnect()
    }

    @Test
    fun acceptanceCase3And4_safetyBlockLldpAlertAndReadonlyQuery() = runBlocking {
        val snapFile = File.createTempFile("snaps_case34", ".json").apply { deleteOnExit() }
        val session = ConsoleSessionManager()
        session.connect(MockSwitchTransport(MockSwitchProfile.HUAWEI_VRP), baudRate = 9600, autoProbeBaud = false)

        val llm = ScriptedLlmClient(
            ArrayDeque(
                listOf(
                    // Case 3b: Uplink port 0/0/24 LLDP recon -> CRITICAL alert
                    toolResponse(
                        "u1",
                        "run_readonly_command",
                        JSONObject().put("command", "display lldp neighbor brief").put("purpose", "查上联邻居")
                    ),
                    toolResponse(
                        "u2",
                        "propose_config_change",
                        JSONObject()
                            .put("target_interface", "GigabitEthernet0/0/24")
                            .put("current_port_config", "UPLINK-TO-CORE")
                            .put("lldp_warning", "CORE-S7706-01")
                            .put("commands", JSONArray(listOf("system-view", "interface GigabitEthernet0/0/24", "return")))
                            .put("rollback_commands", JSONArray())
                            .put("rationale", "测试上联告警")
                    ),
                    // Case 4: Read-only query -> direct ReadonlyResult
                    toolResponse(
                        "r1",
                        "run_readonly_command",
                        JSONObject().put("command", "display interface GigabitEthernet0/0/1").put("purpose", "查端口状态")
                    ),
                    toolResponse(
                        "r2",
                        "answer_readonly_query",
                        JSONObject()
                            .put("summary", "GigabitEthernet0/0/1 当前 UP，千兆全双工，Trunk 模式，学习到 MAC 5489-98ab-1201。")
                            .put("spoken_summary", "0/0/1 口当前正常连接，千兆全双工，Trunk 模式。")
                            .put("details", "Optical RX:-3.2dBm")
                    )
                )
            )
        )

        val orchestrator = AiOrchestrator(session, llm, SnapshotRepository(snapFile))

        // Case 3a: Reboot voice command hard-blocked without touching LLM
        orchestrator.processUserInstruction("重启交换机", testConfig)
        assertTrue(orchestrator.phase.value is AiWorkflowPhase.Blocked)

        // Case 3b: Uplink port triggers CRITICAL LLDP alert
        orchestrator.processUserInstruction("把 24 口改成 access vlan 20", testConfig)
        val uplinkPhase = orchestrator.phase.value as AiWorkflowPhase.ProposingChange
        assertEquals(LldpRiskLevel.CRITICAL, uplinkPhase.proposal.lldpAnalysis.level)
        orchestrator.resetToIdle() // Cancelled -> zero switch changes

        // Case 4: Readonly query returns summary directly and triggers TTS
        var spoken = ""
        orchestrator.processUserInstruction("查一下 1/0/1 的状态和接的什么设备", testConfig) { spoken = it }
        assertTrue(orchestrator.phase.value is AiWorkflowPhase.ReadonlyResult)
        assertTrue(spoken.contains("千兆全双工"))

        session.disconnect()
    }

    @Test
    fun acceptanceCase5_multiTurnDiscussBeforeGeneratingCli() = runBlocking {
        val snapFile = File.createTempFile("snaps_chat", ".json").apply { deleteOnExit() }
        val session = ConsoleSessionManager()
        session.connect(MockSwitchTransport(MockSwitchProfile.HUAWEI_VRP), baudRate = 9600, autoProbeBaud = false)

        val textReplyMsg = JSONObject().put("role", "assistant").put("content", "我查了当前华为 S5735，GE0/0/1 是 Trunk 口（允许 VLAN 10,30），且设备上还没有 VLAN 20。确认要清理原 Trunk 并改成 Access VLAN 20 吗？")
        val llm = ScriptedLlmClient(
            ArrayDeque(
                listOf(
                    // Turn 1: recon then converse with user to confirm intent (no proposal yet!)
                    toolResponse(
                        "d1",
                        "run_readonly_command",
                        JSONObject().put("command", "display interface brief").put("purpose", "查接口现状")
                    ),
                    LlmAssistantResponse(
                        content = textReplyMsg.getString("content"),
                        toolCalls = emptyList(),
                        rawMessageJson = textReplyMsg
                    ),
                    // Turn 2: user confirms -> generate CLI proposal card inside chat
                    toolResponse(
                        "d2",
                        "propose_config_change",
                        JSONObject()
                            .put("target_interface", "GigabitEthernet0/0/1")
                            .put("current_port_config", "port link-type trunk")
                            .put("lldp_warning", "")
                            .put(
                                "commands",
                                JSONArray(listOf("system-view", "vlan 20", "quit", "interface GigabitEthernet0/0/1", "undo port trunk allow-pass vlan all", "port link-type access", "port default vlan 20", "return"))
                            )
                            .put("rollback_commands", JSONArray(listOf("system-view", "interface GigabitEthernet0/0/1", "port link-type trunk", "return")))
                            .put("rationale", "按用户确认的目的生成华为命令")
                    )
                )
            )
        )

        val orchestrator = AiOrchestrator(session, llm, SnapshotRepository(snapFile))

        // Turn 1: voice input -> appears ONLY in chat, AI discusses with user first
        orchestrator.processUserInstruction("我想把 1/0/1 改一下", testConfig, fromVoice = true)
        assertEquals(AiWorkflowPhase.Idle, orchestrator.phase.value)
        assertTrue(orchestrator.chatMessages.value.any { it.text.contains("确认要清理原 Trunk") })
        // Verify raw terminal was NOT polluted with spoken user text
        assertTrue(session.terminalLines.value.none { it.text.contains("我想把 1/0/1 改一下") })

        // Turn 2: user confirms in chat -> AI generates embedded CLI proposal card
        orchestrator.processUserInstruction("确认，帮我生成命令", testConfig, fromVoice = true)
        assertTrue(orchestrator.phase.value is AiWorkflowPhase.ProposingChange)
        assertTrue(orchestrator.chatMessages.value.any { it.proposal != null })

        session.disconnect()
    }

    @Test
    fun acceptanceCase6_reconFailureForcesConvergenceInsteadOfTurnLimit() = runBlocking {
        val snapFile = File.createTempFile("snaps_converge", ".json").apply { deleteOnExit() }
        val session = ConsoleSessionManager()
        session.connect(MockSwitchTransport(MockSwitchProfile.HUAWEI_VRP), baudRate = 9600, autoProbeBaud = false)

        val observedToolsPerTurn = mutableListOf<List<String>>()
        val queue = ArrayDeque(
            listOf(
                // Turn 1: blocked non-readonly recon probe (consecutiveReconFailures -> 1)
                toolResponse(
                    "f1",
                    "run_readonly_command",
                    JSONObject().put("command", "system-view").put("purpose", "尝试进入视图查帮助")
                ),
                // Turn 2: another blocked recon probe (consecutiveReconFailures -> 2)
                toolResponse(
                    "f2",
                    "run_readonly_command",
                    JSONObject().put("command", "user-interface console 0").put("purpose", "尝试进 console 视图")
                ),
                // Turn 3: run_readonly_command MUST be stripped from tools -> LLM converges to propose_config_change
                toolResponse(
                    "f3",
                    "propose_config_change",
                    JSONObject()
                        .put("target_interface", "Console 0")
                        .put("current_port_config", "authentication-mode password")
                        .put("lldp_warning", "")
                        .put(
                            "commands",
                            JSONArray(listOf("system-view", "user-interface console 0", "undo authentication-mode", "return"))
                        )
                        .put("rollback_commands", JSONArray())
                        .put("rationale", "华为 VRP 取消 Console 密码使用 undo authentication-mode")
                )
            )
        )
        val recordingLlm = object : LlmClient {
            override suspend fun chatWithTools(
                config: LlmConfig,
                messages: JSONArray,
                tools: JSONArray
            ): Result<LlmAssistantResponse> {
                val names = (0 until tools.length()).map {
                    tools.getJSONObject(it).getJSONObject("function").getString("name")
                }
                observedToolsPerTurn.add(names)
                return Result.success(queue.removeFirst())
            }

            override suspend fun testConnection(config: LlmConfig): Result<String> = Result.success("OK")
        }

        val orchestrator = AiOrchestrator(session, recordingLlm, SnapshotRepository(snapFile))
        orchestrator.processUserInstruction("帮我去掉 console 密码", testConfig)

        assertEquals(3, observedToolsPerTurn.size)
        assertTrue(observedToolsPerTurn[0].contains("run_readonly_command"))
        assertTrue(observedToolsPerTurn[1].contains("run_readonly_command"))
        // On turn 3 after 2 consecutive recon failures, run_readonly_command MUST be removed to force convergence!
        assertTrue("Expected run_readonly_command stripped on convergence turn, got ${observedToolsPerTurn[2]}",
            !observedToolsPerTurn[2].contains("run_readonly_command"))
        assertTrue(observedToolsPerTurn[2].contains("propose_config_change"))
        assertTrue(orchestrator.phase.value is AiWorkflowPhase.ProposingChange)
        val prop = (orchestrator.phase.value as AiWorkflowPhase.ProposingChange).proposal
        assertTrue(prop.commands.contains("undo authentication-mode"))

        session.disconnect()
    }

    @Test
    fun aiAssistantDoesNotSendCommandsWhileConsoleWaitsForPassword() = runBlocking {
        val snapFile = File.createTempFile("snaps_password_guard", ".json").apply { deleteOnExit() }
        val session = ConsoleSessionManager()
        val transport = PasswordPromptTransport()
        session.connect(transport, baudRate = 9600, autoProbeBaud = false)

        assertEquals(com.switchconsole.ai.model.PromptMode.PASSWORD, session.deviceContext.value.promptMode)

        var llmCalls = 0
        val llm = object : LlmClient {
            override suspend fun chatWithTools(
                config: LlmConfig,
                messages: JSONArray,
                tools: JSONArray
            ): Result<LlmAssistantResponse> {
                llmCalls++
                return Result.failure(IllegalStateException("The LLM should not be called at a password prompt"))
            }

            override suspend fun testConnection(config: LlmConfig): Result<String> = Result.success("OK")
        }
        val orchestrator = AiOrchestrator(session, llm, SnapshotRepository(snapFile))

        orchestrator.processUserInstruction("取消 console 密码", testConfig)

        assertEquals(0, llmCalls)
        assertTrue(transport.writes.all { it.isBlank() })
        assertTrue(orchestrator.chatMessages.value.last().text.contains("没有发送命令"))
        session.disconnect()
    }
}
