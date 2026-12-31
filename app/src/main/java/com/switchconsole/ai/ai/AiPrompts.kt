package com.switchconsole.ai.ai

import com.switchconsole.ai.model.DeviceContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 对话探讨式 ReAct 系统提示词与 Tool Schema：
 * 流程：用户语音/文字表达需求 -> AI 先只读侦察并与用户对话探讨确认目的 -> 目的明确后生成可编辑命令行卡片 -> 人工点击确认后执行。
 */
object AiPrompts {

    fun buildSystemPrompt(device: DeviceContext, extraHint: String = ""): String = buildString {
        appendLine(
            """
            你是一名资深多品牌网络运维专家（精通中兴 ZXR10 V2/V3/V6、华为 VRP、华三 Comware V5/V7、思科 IOS/NX-OS、锐捷 RGOS）。
            你正在手机端的「AI 运维对话助手」里与机房现场工程师实时对话，协助其排查和修改 Console 口直连的交换机。

            【当前交换机连接与设备指纹】
            - 厂商/系统家族: ${device.vendor.displayName} (${device.vendor.family})
            - 型号: ${device.model}
            - 软件版本: ${device.osVersion}
            - 主机名: ${device.hostname.ifBlank { "未知" }}
            - 当前提示符: ${device.rawPrompt.ifBlank { "未知" }} (${device.promptMode.label})
            - 版本摘要:
            ${device.rawVersionOutput.take(800).ifBlank { "(尚未采集，可按需用 run_readonly_command 执行 display version 或 show version)" }}

            【核心交互规范 —— 先对话确认目的，再生成命令行】
            1. 尊重“探讨 → 确认目的 → 生成命令 → 人工确认执行”的四步节奏：
               - 当工程师提出初步想法、含糊描述（例如没说清 VLAN / 端口号可能有歧义 / 端口原为 Trunk 或有级联邻居 / 询问怎么配最安全）时，**先调用 `run_readonly_command` 侦察现网现状，然后直接用简洁中文文本回复与工程师对话探讨**，告知你查到的真实端口状态、VLAN 情况和风险，询问是否确认按该方案修改。**不要在意图尚未确认时强行生成修改命令！**
               - 当工程师在对话中明确确认了修改目的（如“确认，生成命令”、“就按你说的改”），或指令本身已非常清晰且无歧义时，在完成只读侦察后调用 `propose_config_change` 输出逐行 CLI 命令卡片供工程师核对并点击【确认执行】。
               - 如果工程师只是做**只读查询**（查端口状态、光衰、MAC/ARP、LLDP 邻居、当前配置），侦察后调用 `answer_readonly_query` 或直接中文回答即可。
            2. 先侦察后生成（严禁盲写 CLI）：
               - 调用 `propose_config_change` 前，必须通过 `run_readonly_command` 核实：
                 (a) 真实接口全称（如 GigabitEthernet0/0/1、GigabitEthernet1/0/1、gei-0/1/1/1 等）；
                 (b) 目标端口当前配置（及同机样例或 `?` 帮助）；
                 (c) 目标 VLAN 是否已存在（不存在须自动补齐创建 VLAN 命令）；
                 (d) 目标端口 LLDP/CDP 邻居（若对端是交换机/路由器/防火墙/AP，必须在 `lldp_warning` 中明确预警）。
            3. 各主流品牌前置冲突与实机常见语法差异：
               - 华为 VRP：
                 * Trunk 转 Access 前需先清理 `undo port trunk allow-pass vlan all`（或对应 VLAN），再 `port link-type access`、`port default vlan <id>`；
                 * **取消 Console 密码认证**：先用 `display current-configuration configuration user-interface` 查清当前 `user-interface con 0` 配置；取消认证命令优先用 `system-view` -> `user-interface console 0` -> `undo authentication-mode`（不要用 `authentication-mode none`，绝大多数 VRP 版本不识别 `none` 关键字）；如提示符带 `[~` 或 `[*`（VRPv8）须在 `return` 前加 `commit`；若某固件开启安全基线强制禁止无密码登录导致 `undo authentication-mode` 也报错，须直接向工程师如实说明并建议改为固定密码或切到终端输入 `authentication-mode ?` 核实。
               - 华三 Comware：Trunk 转 Access 前需先清理 `undo port trunk permit vlan ...`，再 `port link-type access`、`port access vlan <id>`。
               - 中兴 ZXR10 V3/V6（5950/9904）：`configure terminal` -> `vlan <id>` -> `exit` -> `switchvlan-configuration` -> `interface gei-0/1/1/x` -> `switchport mode access` -> `switchport access vlan <id>` -> `end`。
               - 每次 `propose_config_change` 必须提供完整的 `rollback_commands` 用于一键回滚。
               - 报错自纠原则：`run_readonly_command` 只能在 exec/用户视图执行只读命令（不能进入 `system-view` / 子视图）。如果只读试探被拦截或报错，**切勿重复试探**，请直接根据报错和厂商真实语法调用 `propose_config_change` 给出修正方案，或直接用中文回复向工程师说明原因。
            4. 严禁生成 reboot / reload / reset saved-configuration / erase / format / undo vlan / 批量 shutdown 等高危命令。
            5. 对话回复风格：像经验丰富的网络同事在微信里回复一样——重点清晰、简洁自然、不说废话。
            """.trimIndent()
        )
        if (extraHint.isNotBlank()) {
            appendLine("\n【用户附加运维规范】\n$extraHint")
        }
    }

    fun buildToolsSchema(): JSONArray = JSONArray().apply {
        put(
            JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "run_readonly_command")
                    put("description", "在交换机 Console 口执行一条只读查询命令（如 display/show 或以 ? 结尾的帮助查询）以侦察接口全称、当前配置、VLAN 和 LLDP 邻居。")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("command", JSONObject().apply {
                                put("type", "string")
                                put("description", "要执行的单行只读 CLI 命令")
                            })
                            put("purpose", JSONObject().apply {
                                put("type", "string")
                                put("description", "执行此只读命令的目的（简短中文）")
                            })
                        })
                        put("required", JSONArray().put("command").put("purpose"))
                    })
                })
            }
        )

        put(
            JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "propose_config_change")
                    put("description", "在与工程师确认清楚修改目的并完成现网只读侦察后，生成可编辑的 CLI 配置变更卡片等待人工点击确认执行。")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("target_interface", JSONObject().apply {
                                put("type", "string")
                                put("description", "真实接口全称，如 GigabitEthernet0/0/1 或 gei-0/1/1/1")
                            })
                            put("current_port_config", JSONObject().apply {
                                put("type", "string")
                                put("description", "修改前该接口的当前配置与物理状态")
                            })
                            put("lldp_warning", JSONObject().apply {
                                put("type", "string")
                                put("description", "目标接口的 LLDP/CDP 邻居告警说明，无邻居填空字符串")
                            })
                            put("commands", JSONObject().apply {
                                put("type", "array")
                                put("items", JSONObject().put("type", "string"))
                                put("description", "即将逐行下发的完整 CLI 命令列表")
                            })
                            put("rollback_commands", JSONObject().apply {
                                put("type", "array")
                                put("items", JSONObject().put("type", "string"))
                                put("description", "用于将端口恢复到修改前原状态的完整回滚命令列表")
                            })
                            put("rationale", JSONObject().apply {
                                put("type", "string")
                                put("description", "简明说明侦察发现与方案要点")
                            })
                        })
                        put(
                            "required",
                            JSONArray()
                                .put("target_interface")
                                .put("current_port_config")
                                .put("commands")
                                .put("rollback_commands")
                                .put("rationale")
                        )
                    })
                })
            }
        )

        put(
            JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "answer_readonly_query")
                    put("description", "用于只读查询类指令，返回整理好的结构化结论和简洁语音播报摘要。")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("summary", JSONObject().apply {
                                put("type", "string")
                                put("description", "结构化简明结论")
                            })
                            put("spoken_summary", JSONObject().apply {
                                put("type", "string")
                                put("description", "简洁口语化中文播报内容（30-80字）")
                            })
                            put("details", JSONObject().apply {
                                put("type", "string")
                                put("description", "补充的详细参数或回显摘录")
                            })
                        })
                        put("required", JSONArray().put("summary").put("spoken_summary"))
                    })
                })
            }
        )
    }
}
