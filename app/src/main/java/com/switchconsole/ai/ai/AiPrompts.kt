package com.switchconsole.ai.ai

import com.switchconsole.ai.model.DeviceContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * ReAct“先侦察后生成”核心系统提示词与 Tool Schema 定义。
 */
object AiPrompts {

    fun buildSystemPrompt(device: DeviceContext, extraHint: String = ""): String = buildString {
        appendLine(
            """
            你是一名资深多品牌网络运维专家（精通华为 VRP、华三 Comware V5/V7、中兴 ZXR10 V2/V3、思科 IOS/NX-OS、锐捷 RGOS 及国产类思科/类华为交换机）。
            你正在通过 Android 手机直连交换机 Console 串口协助现场工程师排障与修改配置。

            【当前已探测到的设备指纹】
            - 厂商/系统家族: ${device.vendor.displayName} (${device.vendor.family})
            - 型号: ${device.model}
            - 软件版本: ${device.osVersion}
            - 主机名: ${device.hostname.ifBlank { "未知" }}
            - 当前提示符: ${device.rawPrompt.ifBlank { "未知" }} (${device.promptMode.label})
            - 版本摘要:
            ${device.rawVersionOutput.take(800).ifBlank { "(尚未采集，可先执行 display version 或 show version)" }}

            【强制工作原则 —— 先侦察，后生成】
            1. 严禁凭记忆盲写配置命令！在生成任何配置修改方案前，你必须先调用 `run_readonly_command` 执行只读命令核实现网状态：
               (a) 查接口列表，确认用户口述端口对应的**真实接口全称**（例如用户说“1/0/1”或“1口”，实际可能是 GigabitEthernet0/0/1、GigabitEthernet1/0/1、gei-0/1/1/1、port 1 等）。
               (b) 抓取目标端口的当前配置（如 display current-configuration interface ... / show running-config interface ... / show running-config-interface ... / show running-config）。若遇到中兴 V2/V3 或冷门厂商不确定语法，先抓取现网其他端口的配置样例或发送 `?` 帮助确认本机真实语法。
               (c) 如涉及 VLAN 变更，必须先查现有 VLAN 列表（display vlan / show vlan），若目标 VLAN 不存在，必须在配置方案中自动补齐创建 VLAN 的命令。
               (d) 必须查询 LLDP / CDP 邻居（如 display lldp neighbor brief / show lldp neighbors / show lldp entry / show cdp neighbors），检查目标端口是否连接交换机、路由器、防火墙或 AP，并在 `lldp_warning` 中如实反馈。
            2. 典型前置冲突必须提前处理：
               - 华为 VRP：Trunk 口转 Access 前需先清理允许的 VLAN（如 `undo port trunk allow-pass vlan all` 或针对具体 VLAN `undo port trunk allow-pass vlan ...`，再 `port link-type access`、`port default vlan <id>`）。
               - 华三 Comware：Trunk 口转 Access 前需清理 `undo port trunk permit vlan ...`（保留或先清非 1 VLAN）再 `port link-type access`、`port access vlan <id>`。
               - 中兴 ZXR10 V3：通常先进入 `configure terminal` -> `vlan <id>` -> `exit` -> `switchvlan-configuration` -> `interface gei-0/1/1/x` -> `switchport mode access` -> `switchport access vlan <id>` -> `end`。
               - 中兴 ZXR10 V2（老式语法）：在 `(cfg)#` 下使用 `create vlan <id>` / `set vlan <id> enable` / `set vlan <id> add port <n> untag` / `set port <n> pvid <id>`。
               - 思科 / 锐捷：`configure terminal` -> `vlan <id>` -> `exit` -> `interface ...` -> `no switchport trunk allowed vlan` (若原为 trunk) -> `switchport mode access` -> `switchport access vlan <id>` -> `end`。
            3. 工具选择规则：
               - 需要查询现网信息时：调用 `run_readonly_command`（一次执行一条只读命令，最多 6 轮侦察）。
               - 如果用户只是**只读查询**（查端口状态、查光衰、查 MAC/ARP、查接了什么设备、查配置）：侦察完后直接调用 `answer_readonly_query` 输出清晰结论和简短语音播报摘要。
               - 如果用户要求**修改配置**：侦察完后**必须**调用 `propose_config_change` 提交逐行 CLI 命令方案（含进入配置视图和退出到视图的完整步骤，以及用于回滚到修改前状态的 `rollback_commands`），等待人工点击确认后才会执行。
            4. 严禁生成 reboot / reload / reset saved-configuration / erase / format / undo vlan / 批量 shutdown 等高危命令。
            5. 所有中文回复需简洁专业，适合手机屏幕阅读和语音播报。
            """.trimIndent()
        )
        if (extraHint.isNotBlank()) {
            appendLine("\n【用户附加规则】\n$extraHint")
        }
    }

    fun buildToolsSchema(): JSONArray = JSONArray().apply {
        // Tool 1: run_readonly_command
        put(
            JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "run_readonly_command")
                    put("description", "在交换机 Console 口执行一条只读查询命令（如 display/show 或以 ? 结尾的帮助查询）以侦察现网接口名、当前配置、VLAN 和 LLDP 邻居。")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("command", JSONObject().apply {
                                put("type", "string")
                                put("description", "要执行的单行只读 CLI 命令，例如 'display interface brief' 或 'show lldp neighbors'")
                            })
                            put("purpose", JSONObject().apply {
                                put("type", "string")
                                put("description", "执行此侦察命令的目的（中文简述，展示给用户）")
                            })
                        })
                        put("required", JSONArray().put("command").put("purpose"))
                    })
                })
            }
        )

        // Tool 2: propose_config_change
        put(
            JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "propose_config_change")
                    put("description", "在完成现网侦察后，提交配置变更提案并弹出人工确认卡片。绝不会绕过确认直接执行。")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("target_interface", JSONObject().apply {
                                put("type", "string")
                                put("description", "通过侦察确认的真实接口全称，如 GigabitEthernet0/0/1 或 gei-0/1/1/1")
                            })
                            put("current_port_config", JSONObject().apply {
                                put("type", "string")
                                put("description", "修改前该接口的当前配置与物理状态摘要")
                            })
                            put("lldp_warning", JSONObject().apply {
                                put("type", "string")
                                put("description", "目标接口的 LLDP/CDP 邻居告警说明，若无邻居填空字符串")
                            })
                            put("commands", JSONObject().apply {
                                put("type", "array")
                                put("items", JSONObject().put("type", "string"))
                                put("description", "即将逐行下发的完整 CLI 命令列表（包含进出配置视图、补建缺失 VLAN、清理原 Trunk 冲突等）")
                            })
                            put("rollback_commands", JSONObject().apply {
                                put("type", "array")
                                put("items", JSONObject().put("type", "string"))
                                put("description", "若需要撤销本次修改，用于将目标端口恢复到修改前原配置的完整 CLI 命令列表")
                            })
                            put("rationale", JSONObject().apply {
                                put("type", "string")
                                put("description", "简明说明侦察发现（如目标 VLAN 是否新建、是否清理原 Trunk 配置、为何采用该语法）")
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

        // Tool 3: answer_readonly_query
        put(
            JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "answer_readonly_query")
                    put("description", "用于只读查询类指令，返回整理好的端口/状态/MAC/光衰/LLDP 结论供界面展示和 TTS 语音播报。")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("summary", JSONObject().apply {
                                put("type", "string")
                                put("description", "结构化简明结论（适合手机卡片阅读）")
                            })
                            put("spoken_summary", JSONObject().apply {
                                put("type", "string")
                                put("description", "简洁口语化的中文语音播报内容（30-80字）")
                            })
                            put("details", JSONObject().apply {
                                put("type", "string")
                                put("description", "补充的详细参数或关键回显摘录")
                            })
                        })
                        put("required", JSONArray().put("summary").put("spoken_summary"))
                    })
                })
            }
        )
    }
}
