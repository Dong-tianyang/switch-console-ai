package com.switchconsole.ai.transport

import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.ConnectionType
import com.switchconsole.ai.model.MockSwitchProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 内置三品牌真实语法仿真交换机，用于无硬件离线调试与验收测试：
 * - 中兴 ZXR10 5950 / 9904 (V3: switchvlan-configuration / gei-0/1/1/1)
 * - 华为 S5735 (VRP: 含 Trunk 转 Access 冲突报错、--More-- 分页、LLDP 核心上联邻居)
 * - 华三 S5130S (Comware V7: 含 Trunk 清理、AP 与汇聚上联 LLDP)
 */
class MockSwitchTransport(
    val profile: MockSwitchProfile = MockSwitchProfile.ZTE_V3
) : ConsoleTransport {

    data class MockPort(
        val name: String,
        val shortId: String,
        var linkType: String, // access / trunk / hybrid
        var pvid: Int,
        val trunkVlans: MutableSet<Int> = mutableSetOf(),
        var adminUp: Boolean = true,
        var linkUp: Boolean = true,
        var speed: String = "1000M",
        var duplex: String = "Full",
        var description: String = "",
        var macList: List<String> = emptyList(),
        var opticalInfo: String = "RX:-3.2dBm / TX:-2.1dBm",
        var lldpNeighbor: String? = null,
        var lldpRemotePort: String? = null
    )

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _incomingBytes = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val incomingBytes: SharedFlow<ByteArray> = _incomingBytes.asSharedFlow()

    private val inputBuffer = StringBuilder()
    private val vlans = mutableSetOf(1, 10, 30)
    private val ports = LinkedHashMap<String, MockPort>()

    private var pagingDisabled = false
    private var pendingPagedOutput: List<String> = emptyList()
    private var waitingSaveConfirm = false
    private var waitingAuthConfirm = false
    private var consolePasswordRequired = true
    private var configMode: String = "EXEC" // EXEC, SYS, INTF, VLAN, SWITCHVLAN
    private var activeInterface: String? = null
    private var currentBaud = 9600

    init {
        initProfileState()
    }

    private fun initProfileState() {
        ports.clear()
        vlans.clear()
        vlans.addAll(listOf(1, 10, 30)) // Intentionally omit VLAN 20 to verify auto-creation
        pagingDisabled = false
        consolePasswordRequired = true
        waitingSaveConfirm = false
        waitingAuthConfirm = false
        configMode = "EXEC"
        activeInterface = null

        when (profile) {
            MockSwitchProfile.ZTE_V3 -> {
                ports["gei-0/1/1/1"] = MockPort(
                    name = "gei-0/1/1/1",
                    shortId = "0/1/1/1",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "Terminal-01",
                    macList = listOf("a4b1-c100-0101 (VLAN 10)")
                )
                ports["gei-0/1/1/2"] = MockPort(
                    name = "gei-0/1/1/2",
                    shortId = "0/1/1/2",
                    linkType = "access",
                    pvid = 10,
                    description = "IP-Camera-02",
                    macList = listOf("a4b1-c100-0202 (VLAN 10)")
                )
                ports["xgei-0/1/1/25"] = MockPort(
                    name = "xgei-0/1/1/25",
                    shortId = "0/1/1/25",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    speed = "10000M",
                    description = "UPLINK-ZTE-9904-CORE",
                    lldpNeighbor = "ZXR10-9904-CORE",
                    lldpRemotePort = "xgei-0/2/0/1"
                )
            }

            MockSwitchProfile.HUAWEI_VRP -> {
                ports["GigabitEthernet0/0/1"] = MockPort(
                    name = "GigabitEthernet0/0/1",
                    shortId = "0/0/1",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "Office-Desk-01",
                    macList = listOf("5489-98ab-1201 (VLAN 10)")
                )
                ports["GigabitEthernet0/0/2"] = MockPort(
                    name = "GigabitEthernet0/0/2",
                    shortId = "0/0/2",
                    linkType = "access",
                    pvid = 10,
                    description = "Printer-Area",
                    macList = listOf("001b-21aa-3302 (VLAN 10)")
                )
                ports["GigabitEthernet0/0/24"] = MockPort(
                    name = "GigabitEthernet0/0/24",
                    shortId = "0/0/24",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(1, 10, 30),
                    description = "UPLINK-TO-CORE",
                    lldpNeighbor = "CORE-S7706-01",
                    lldpRemotePort = "XGigabitEthernet1/0/1"
                )
            }

            MockSwitchProfile.H3C_COMWARE -> {
                ports["GigabitEthernet1/0/1"] = MockPort(
                    name = "GigabitEthernet1/0/1",
                    shortId = "1/0/1",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(1, 10, 30),
                    description = "Workstation-101",
                    macList = listOf("3c52-8211-4401 (VLAN 10)")
                )
                ports["GigabitEthernet1/0/2"] = MockPort(
                    name = "GigabitEthernet1/0/2",
                    shortId = "1/0/2",
                    linkType = "trunk",
                    pvid = 10,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "AP-Floor3",
                    lldpNeighbor = "H3C-WA6320-AP03",
                    lldpRemotePort = "GE0/0/1"
                )
                ports["GigabitEthernet1/0/24"] = MockPort(
                    name = "GigabitEthernet1/0/24",
                    shortId = "1/0/24",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(1, 10, 30),
                    description = "UPLINK-AGG",
                    lldpNeighbor = "H3C-S6850-AGG01",
                    lldpRemotePort = "Ten-GigabitEthernet1/0/49"
                )
            }
        }
    }

    private fun currentPrompt(): String = when (profile) {
        MockSwitchProfile.ZTE_V3 -> when (configMode) {
            "SYS" -> "ZXR10-5950(config)#"
            "SWITCHVLAN" -> "ZXR10-5950(config-swvlan)#"
            "INTF" -> "ZXR10-5950(config-swvlan-if-${activeInterface ?: "gei-0/1/1/1"})#"
            "VLAN" -> "ZXR10-5950(config-vlan)#"
            else -> "ZXR10-5950#"
        }

        MockSwitchProfile.HUAWEI_VRP -> when (configMode) {
            "SYS" -> "[HUAWEI-S5735]"
            "CONSOLE" -> "[HUAWEI-S5735-ui-console0]"
            "INTF" -> "[HUAWEI-S5735-${activeInterface ?: "GE0/0/1"}]"
            "VLAN" -> "[HUAWEI-S5735-vlan]"
            else -> "<HUAWEI-S5735>"
        }

        MockSwitchProfile.H3C_COMWARE -> when (configMode) {
            "SYS" -> "[H3C-S5130S]"
            "INTF" -> "[H3C-S5130S-${activeInterface ?: "GE1/0/1"}]"
            "VLAN" -> "[H3C-S5130S-vlan]"
            else -> "<H3C-S5130S>"
        }
    }

    override suspend fun connect(baudRate: Int): Result<Unit> {
        currentBaud = baudRate
        initProfileState()
        _state.value = ConnectionState.Connected(
            type = ConnectionType.MOCK_SWITCH,
            label = "模拟: ${profile.displayName}",
            detail = "内置离线仿真 (${baudRate} 8N1)",
            baudRate = baudRate
        )
        delay(80)
        emitText("\r\nConnected to Simulator [${profile.displayName}]\r\n${currentPrompt()}")
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        _state.value = ConnectionState.Disconnected
    }

    override suspend fun setBaudRate(baudRate: Int): Result<Unit> {
        currentBaud = baudRate
        val cur = _state.value
        if (cur is ConnectionState.Connected) {
            _state.value = cur.copy(
                detail = "内置离线仿真 (${baudRate} 8N1)",
                baudRate = baudRate
            )
        }
        return Result.success(Unit)
    }

    override suspend fun write(data: ByteArray): Result<Unit> {
        val str = String(data, Charsets.UTF_8)
        for (ch in str) {
            when {
                ch.code == 3 -> {
                    inputBuffer.clear()
                    pendingPagedOutput = emptyList()
                    waitingSaveConfirm = false
                    emitText("^C\r\n${currentPrompt()}")
                }
                ch == ' ' && pendingPagedOutput.isNotEmpty() -> {
                    emitNextPage()
                }
                ch == '?' -> {
                    val partial = inputBuffer.toString()
                    inputBuffer.clear()
                    emitText("$partial?\r\n${buildHelpOutput(partial)}\r\n${currentPrompt()}")
                }
                ch == '\r' || ch == '\n' -> {
                    if (ch == '\n' && inputBuffer.isEmpty()) continue
                    val line = inputBuffer.toString().trim()
                    inputBuffer.clear()
                    handleCommand(line)
                }
                else -> inputBuffer.append(ch)
            }
        }
        return Result.success(Unit)
    }

    private suspend fun emitText(text: String) {
        delay(25)
        _incomingBytes.emit(text.toByteArray(Charsets.UTF_8))
    }

    private suspend fun emitWithOptionalPaging(cmdEcho: String, fullOutput: String) {
        val lines = fullOutput.lines()
        if (!pagingDisabled && lines.size > 10) {
            val first = lines.take(8).joinToString("\r\n")
            pendingPagedOutput = lines.drop(8)
            emitText("$cmdEcho\r\n$first\r\n  ---- More ---- ")
        } else {
            emitText("$cmdEcho\r\n$fullOutput\r\n${currentPrompt()}")
        }
    }

    private suspend fun emitNextPage() {
        if (pendingPagedOutput.isEmpty()) return
        val next = pendingPagedOutput.take(8).joinToString("\r\n")
        pendingPagedOutput = pendingPagedOutput.drop(8)
        if (pendingPagedOutput.isNotEmpty()) {
            emitText("\r\n$next\r\n  ---- More ---- ")
        } else {
            emitText("\r\n$next\r\n${currentPrompt()}")
        }
    }

    private suspend fun handleCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        val lower = cmd.lowercase()

        if (waitingAuthConfirm) {
            waitingAuthConfirm = false
            if (lower == "y") consolePasswordRequired = false
            emitText("$cmd\r\n${currentPrompt()}")
            return
        }
        if (profile == MockSwitchProfile.HUAWEI_VRP) {
            when {
                lower == "display user-interface console 0" -> {
                    val mode = if (consolePasswordRequired) "P" else "N"
                    emitText("$cmd\r\n  Idx  Type  Tx/Rx    Modem Privi ActualPrivi Auth\r\n  0    CON 0 9600     -     15    15          $mode\r\n${currentPrompt()}")
                    return
                }
                configMode == "SYS" && lower == "user-interface console 0" -> {
                    configMode = "CONSOLE"
                    emitText("$cmd\r\n${currentPrompt()}")
                    return
                }
                configMode == "CONSOLE" && lower == "authentication-mode none" -> {
                    waitingAuthConfirm = true
                    emitText("$cmd\r\nChange console authentication mode? [Y/N]")
                    return
                }
            }
        }

        if (waitingSaveConfirm) {
            waitingSaveConfirm = false
            if (lower.startsWith("y")) {
                emitText("$cmd\r\nSaving configuration to flash... Done.\r\n${currentPrompt()}")
            } else {
                emitText("$cmd\r\nSave cancelled.\r\n${currentPrompt()}")
            }
            return
        }

        if (cmd.isEmpty()) {
            emitText("\r\n${currentPrompt()}")
            return
        }

        if (lower.startsWith("screen-length 0") || lower == "screen-length disable" || lower.startsWith("terminal length 0")) {
            pagingDisabled = true
            emitText("$cmd\r\nInfo: Screen length set to 0 (pagination disabled).\r\n${currentPrompt()}")
            return
        }

        if (lower == "display version" || lower == "dis ver" || lower == "show version" || lower == "sh ver") {
            emitWithOptionalPaging(cmd, buildVersionOutput())
            return
        }

        if (lower == "save" || lower == "save force") {
            if (lower == "save force") {
                emitText("$cmd\r\nConfiguration saved successfully.\r\n${currentPrompt()}")
            } else {
                waitingSaveConfirm = true
                emitText("$cmd\r\nThe current configuration will be written to the device. Are you sure to continue?[Y/N]")
            }
            return
        }
        if (lower == "write" || lower == "write memory") {
            emitText("$cmd\r\nBuilding configuration...\r\n[OK]\r\n${currentPrompt()}")
            return
        }

        if (lower == "return" || lower == "end") {
            configMode = "EXEC"
            activeInterface = null
            emitText("$cmd\r\n${currentPrompt()}")
            return
        }
        if (lower == "quit" || lower == "exit") {
            configMode = when (configMode) {
                "INTF" -> if (profile == MockSwitchProfile.ZTE_V3) "SWITCHVLAN" else "SYS"
                "SWITCHVLAN", "VLAN", "CONSOLE" -> "SYS"
                "SYS" -> "EXEC"
                else -> "EXEC"
            }
            if (configMode != "INTF") activeInterface = null
            emitText("$cmd\r\n${currentPrompt()}")
            return
        }

        if (lower == "system-view" || lower == "sys" || lower == "configure terminal" || lower == "conf t" || lower == "config") {
            configMode = "SYS"
            emitText("$cmd\r\nEnter configuration view, return user view with Ctrl+Z or return/end.\r\n${currentPrompt()}")
            return
        }

        if (lower == "switchvlan-configuration" && profile == MockSwitchProfile.ZTE_V3) {
            configMode = "SWITCHVLAN"
            emitText("$cmd\r\n${currentPrompt()}")
            return
        }

        if (lower.startsWith("display ") || lower.startsWith("dis ") || lower.startsWith("show ") || lower.startsWith("sh ")) {
            val out = handleShowOrDisplay(cmd, lower)
            emitWithOptionalPaging(cmd, out)
            return
        }

        val vlanMatch = Regex("^vlan\\s+(\\d+)$").find(lower)
        if (vlanMatch != null && (configMode == "SYS" || configMode == "VLAN" || configMode == "INTF")) {
            val vid = vlanMatch.groupValues[1].toInt()
            vlans.add(vid)
            configMode = "VLAN"
            emitText("$cmd\r\nInfo: VLAN $vid created/entered.\r\n${currentPrompt()}")
            return
        }

        if (lower.startsWith("interface ") || lower.startsWith("int ")) {
            val token = cmd.substringAfter(" ").trim()
            val matched = findPort(token)
            if (matched == null) {
                emitText("$cmd\r\nError: Invalid interface name '$token'.\r\n${currentPrompt()}")
            } else {
                activeInterface = matched.name
                configMode = "INTF"
                emitText("$cmd\r\n${currentPrompt()}")
            }
            return
        }

        if (configMode == "INTF" && activeInterface != null) {
            val port = ports[activeInterface]!!
            val response = handleInterfaceCommand(port, cmd, lower)
            emitText("$cmd\r\n$response\r\n${currentPrompt()}")
            return
        }

        emitText("$cmd\r\n% Unrecognized command found at '^' position: $cmd\r\n${currentPrompt()}")
    }

    private fun parseVlanSelection(selection: String): Set<Int> = buildSet {
        val entries = Regex("""(\d+)(?:\s+to\s+(\d+))?""").findAll(selection)
        for (entry in entries) {
            val start = entry.groupValues[1].toIntOrNull()?.takeIf { it in 1..4094 } ?: continue
            val end = entry.groupValues[2].toIntOrNull()?.takeIf { it in start..4094 } ?: start
            addAll(start..end)
        }
    }

    private fun handleInterfaceCommand(port: MockPort, cmd: String, lower: String): String {
        return when (profile) {
            MockSwitchProfile.HUAWEI_VRP -> {
                when {
                    lower == "port link-type access" -> {
                        if (port.linkType == "trunk" && port.trunkVlans.any { it != 1 }) {
                            "Error: Please renew the default configurations. (Trunk port still allows VLANs ${port.trunkVlans.sorted()})"
                        } else {
                            port.linkType = "access"
                            port.trunkVlans.clear()
                            "Info: Port ${port.name} link-type changed to access."
                        }
                    }
                    lower == "port link-type trunk" -> {
                        port.linkType = "trunk"
                        "Info: Port ${port.name} link-type changed to trunk."
                    }
                    lower.startsWith("undo port trunk allow-pass vlan") -> {
                        val selection = lower.removePrefix("undo port trunk allow-pass vlan").trim()
                        if (selection == "all") port.trunkVlans.clear()
                        else port.trunkVlans.removeAll(parseVlanSelection(selection))
                        "Info: Removed trunk allowed VLANs on ${port.name}."
                    }
                    lower.startsWith("port trunk allow-pass vlan") -> {
                        val selection = lower.removePrefix("port trunk allow-pass vlan").trim()
                        if (selection == "all") port.trunkVlans.addAll(vlans)
                        else port.trunkVlans.addAll(parseVlanSelection(selection))
                        "Info: Updated trunk allowed VLANs."
                    }
                    lower.startsWith("port default vlan ") -> {
                        val vid = Regex("\\d+").find(lower)?.value?.toInt() ?: 1
                        if (vid !in vlans) "Error: The VLAN $vid does not exist."
                        else {
                            port.pvid = vid
                            "Info: Default VLAN on ${port.name} set to $vid."
                        }
                    }
                    lower == "undo port default vlan" -> {
                        port.pvid = 1
                        "Info: Default VLAN reset to 1."
                    }
                    lower.startsWith("description ") -> {
                        port.description = cmd.substringAfter(" ").trim()
                        "Info: Description updated."
                    }
                    else -> "Error: Unrecognized command '$cmd' in Huawei interface view."
                }
            }

            MockSwitchProfile.H3C_COMWARE -> {
                when {
                    lower == "port link-type access" -> {
                        if (port.linkType == "trunk" && port.trunkVlans.any { it != 1 }) {
                            "Error: Please remove permitted VLANs on trunk port first."
                        } else {
                            port.linkType = "access"
                            port.trunkVlans.clear()
                            "Port ${port.name} link-type set to access."
                        }
                    }
                    lower == "port link-type trunk" -> {
                        port.linkType = "trunk"
                        "Port ${port.name} link-type set to trunk."
                    }
                    lower.startsWith("undo port trunk permit vlan") -> {
                        if (lower.contains("all")) port.trunkVlans.clear()
                        else Regex("\\d+").findAll(lower).forEach { port.trunkVlans.remove(it.value.toInt()) }
                        "Removed trunk permit VLANs."
                    }
                    lower.startsWith("port trunk permit vlan") -> {
                        Regex("\\d+").findAll(lower).forEach { port.trunkVlans.add(it.value.toInt()) }
                        "Updated trunk permit VLANs."
                    }
                    lower.startsWith("port access vlan ") -> {
                        val vid = Regex("\\d+").find(lower)?.value?.toInt() ?: 1
                        if (vid !in vlans) "Error: VLAN $vid does not exist."
                        else {
                            port.pvid = vid
                            "Port ${port.name} added to access VLAN $vid."
                        }
                    }
                    lower.startsWith("description ") -> {
                        port.description = cmd.substringAfter(" ").trim()
                        "Description updated."
                    }
                    else -> "% Unrecognized command '$cmd'."
                }
            }

            MockSwitchProfile.ZTE_V3 -> {
                when {
                    lower == "switchport mode access" -> {
                        port.linkType = "access"
                        port.trunkVlans.clear()
                        "Success."
                    }
                    lower == "switchport mode trunk" -> {
                        port.linkType = "trunk"
                        "Success."
                    }
                    lower.startsWith("switchport access vlan ") -> {
                        val vid = Regex("\\d+").find(lower)?.value?.toInt() ?: 1
                        if (vid !in vlans) "%Error: VLAN $vid not created."
                        else {
                            port.pvid = vid
                            "Success: ${port.name} access vlan $vid."
                        }
                    }
                    lower.startsWith("switchport trunk vlan ") -> {
                        Regex("\\d+").findAll(lower).forEach { port.trunkVlans.add(it.value.toInt()) }
                        "Success."
                    }
                    lower.startsWith("no switchport trunk vlan") -> {
                        port.trunkVlans.clear()
                        "Success."
                    }
                    else -> "%Error: Invalid command '$cmd'."
                }
            }
        }
    }

    private fun handleShowOrDisplay(cmd: String, lower: String): String {
        return when {
            lower == "display cpu-usage" -> "CPU utilization: 8%"
            lower == "display memory-usage" -> "Memory utilization: 34%"
            lower == "display temperature" -> "Board 0 temperature: 41 C"
            lower.contains("lldp") || lower.contains("cdp") -> buildLldpOutput()
            lower.contains("vlan") -> buildVlanOutput()
            lower.contains("mac-address") || lower.contains("mac address") || lower.contains("mac ") -> buildMacOutput()
            lower.contains("current-configuration interface") ||
                lower.contains("cur int") ||
                lower.contains("running-config interface") ||
                lower.contains("running-config-interface") ||
                lower.contains("run int") -> {
                val token = cmd.substringAfter("interface", "").ifBlank {
                    cmd.substringAfter("int ", "")
                }.trim()
                val port = findPort(token)
                if (port != null) buildPortConfig(port)
                else "Error: Interface '$token' not found. Available: ${ports.keys.joinToString(", ")}"
            }
            lower.contains("current-configuration") || lower.contains("running-config") -> {
                buildString {
                    appendLine("! Running Configuration (${profile.displayName})")
                    appendLine("vlan batch ${vlans.sorted().joinToString(" ")}")
                    appendLine("#")
                    ports.values.forEach {
                        appendLine(buildPortConfig(it))
                        appendLine("#")
                    }
                }
            }
            lower.contains("brief") || lower.contains("status") -> buildInterfaceBriefOutput()
            lower.contains("interface ") || lower.contains("int ") || lower.contains("port ") -> {
                val token = cmd.substringAfterLast(" ").trim()
                val port = findPort(token)
                if (port != null) buildPortDetail(port) else buildInterfaceBriefOutput()
            }
            else -> buildInterfaceBriefOutput()
        }
    }

    private fun findPort(token: String): MockPort? {
        val clean = token.trim().lowercase()
            .removePrefix("gigabitethernet")
            .removePrefix("gei-")
            .removePrefix("xgei-")
            .removePrefix("ge")
            .removePrefix("port")
            .trim()
        ports.values.firstOrNull { it.name.equals(token.trim(), ignoreCase = true) }?.let { return it }
        ports.values.firstOrNull { it.shortId.equals(clean, ignoreCase = true) }?.let { return it }
        val lastNum = clean.substringAfterLast("/").takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        if (lastNum != null) {
            ports.values.firstOrNull { it.shortId.endsWith("/$lastNum") || it.shortId == lastNum }?.let { return it }
        }
        return null
    }

    private fun buildVersionOutput(): String = when (profile) {
        MockSwitchProfile.ZTE_V3 -> """
            ZTE ZXR10 ROS Software, Version V3.00.20 (5950-36TM-H)
            ZXR10 5950-36TM-H Switch, Copyright (c) 2001-2024 ZTE Corporation
            System uptime is 63 days, 4 hours, 15 minutes
            Mainboard: 5950-36TM-H, Hardware Version: V2.1
            BootROM Version: V3.0.12
            Running Image: /flash/img/zxr10_5950_v3.bin
            Interface naming: gei-0/1/1/x, xgei-0/1/1/x
            VLAN configuration mode: switchvlan-configuration
            Memory: 2048 MB
            Flash: 512 MB
            Temperature: 41C
        """.trimIndent()

        MockSwitchProfile.HUAWEI_VRP -> """
            Huawei Versatile Routing Platform Software
            VRP (R) software, Version 5.170 (S5735 V200R021C00SPC100)
            Copyright (C) 2000-2023 HUAWEI TECH Co., Ltd.
            HUAWEI S5735-L24T4S-A Routing Switch uptime is 42 days, 11 hours, 20 minutes
            Device status: Normal
            Hardware version: VER.A
            Memory size: 512 Mbytes
            Flash size: 256 Mbytes
            Patch Version: None
            System MAC: 5489-9800-0001
            CPU utilization: 8%
        """.trimIndent()

        MockSwitchProfile.H3C_COMWARE -> """
            H3C Comware Software, Version 7.1.070, Release 6326P03
            Copyright (c) 2004-2023 New H3C Technologies Co., Ltd. All rights reserved.
            H3C S5130S-28P-EI uptime is 18 weeks, 3 days, 5 hours, 12 minutes
            Last reboot reason : Cold reboot
            Boot image: flash:/s5130s_ei-cmw710-boot-r6326p03.bin
            System image: flash:/s5130s_ei-cmw710-system-r6326p03.bin
            PCB Version: Ver.B
            CPU: ARMv7 800MHz
            Memory: 512MB DDR3
            Flash: 256MB
            Temperature: 38C
        """.trimIndent()
    }

    private fun buildInterfaceBriefOutput(): String = buildString {
        appendLine("Interface                  Status   Protocol  Speed    Duplex  Mode    VLAN   Description")
        appendLine("-----------------------------------------------------------------------------------------")
        ports.values.forEach { p ->
            val st = if (p.adminUp && p.linkUp) "UP" else "DOWN"
            val vlanInfo = if (p.linkType == "trunk") "T:${p.trunkVlans.sorted().joinToString(",")}" else "A:${p.pvid}"
            appendLine(
                String.format(
                    "%-26s %-8s %-9s %-8s %-7s %-7s %-6s %s",
                    p.name, st, st, p.speed, p.duplex, p.linkType, vlanInfo, p.description
                )
            )
        }
    }

    private fun buildPortConfig(p: MockPort): String = when (profile) {
        MockSwitchProfile.HUAWEI_VRP -> buildString {
            appendLine("interface ${p.name}")
            if (p.description.isNotBlank()) appendLine(" description ${p.description}")
            appendLine(" port link-type ${p.linkType}")
            if (p.linkType == "access") {
                appendLine(" port default vlan ${p.pvid}")
            } else {
                appendLine(" port trunk allow-pass vlan ${p.trunkVlans.sorted().joinToString(" ")}")
            }
            append("return")
        }

        MockSwitchProfile.H3C_COMWARE -> buildString {
            appendLine("interface ${p.name}")
            if (p.description.isNotBlank()) appendLine(" description ${p.description}")
            appendLine(" port link-type ${p.linkType}")
            if (p.linkType == "access") {
                appendLine(" port access vlan ${p.pvid}")
            } else {
                appendLine(" port trunk permit vlan ${p.trunkVlans.sorted().joinToString(" ")}")
            }
            append("return")
        }

        MockSwitchProfile.ZTE_V3 -> buildString {
            appendLine("switchvlan-configuration")
            appendLine(" interface ${p.name}")
            appendLine("  switchport mode ${p.linkType}")
            if (p.linkType == "access") {
                appendLine("  switchport access vlan ${p.pvid}")
            } else {
                appendLine("  switchport trunk vlan ${p.trunkVlans.sorted().joinToString(",")}")
            }
            append(" !")
        }
    }

    private fun buildPortDetail(p: MockPort): String = buildString {
        appendLine("${p.name} current state : ${if (p.linkUp) "UP" else "DOWN"}")
        appendLine("Line protocol current state : ${if (p.linkUp) "UP" else "DOWN"}")
        appendLine("Description: ${p.description}")
        appendLine("Speed: ${p.speed}, Duplex: ${p.duplex}")
        appendLine("Link-type: ${p.linkType}, PVID: ${p.pvid}, Trunk VLANs: ${p.trunkVlans.sorted().joinToString(",")}")
        appendLine("Optical/Transceiver: ${p.opticalInfo}")
        appendLine("Learned MACs: ${p.macList.ifEmpty { listOf("None") }.joinToString("; ")}")
        appendLine("LLDP Neighbor: ${p.lldpNeighbor ?: "None"} ${p.lldpRemotePort?.let { "($it)" } ?: ""}")
    }

    private fun buildVlanOutput(): String = buildString {
        appendLine("Total VLANs: ${vlans.size}")
        appendLine("VLAN ID   Status    Ports")
        appendLine("--------------------------------------------------")
        vlans.sorted().forEach { vid ->
            val members = ports.values.filter {
                (it.linkType == "access" && it.pvid == vid) || (it.linkType == "trunk" && vid in it.trunkVlans)
            }.joinToString(", ") { it.name }
            appendLine(String.format("%-9d Active    %s", vid, members.ifBlank { "-" }))
        }
    }

    private fun buildLldpOutput(): String = buildString {
        appendLine("Local Intf                 Neighbor Device            Neighbor Intf")
        appendLine("-----------------------------------------------------------------------")
        val neighbors = ports.values.filter { it.lldpNeighbor != null }
        if (neighbors.isEmpty()) {
            appendLine("No LLDP/CDP neighbors found.")
        } else {
            neighbors.forEach { p ->
                appendLine(String.format("%-26s %-26s %s", p.name, p.lldpNeighbor, p.lldpRemotePort ?: "-"))
            }
        }
    }

    private fun buildMacOutput(): String = buildString {
        appendLine("MAC Address          VLAN    Interface")
        appendLine("--------------------------------------------------")
        ports.values.forEach { p ->
            p.macList.forEach { m ->
                appendLine("$m -> ${p.name}")
            }
        }
    }

    private fun buildHelpOutput(partial: String): String = when (profile) {
        MockSwitchProfile.HUAWEI_VRP -> """
            Available commands for '$partial':
              port link-type { access | trunk | hybrid }
              port default vlan <vlan-id>
              undo port trunk allow-pass vlan { all | <vlan-id> }
              display current-configuration interface <name>
              display interface brief
              display lldp neighbor brief
        """.trimIndent()

        MockSwitchProfile.H3C_COMWARE -> """
            Available H3C Comware commands for '$partial':
              port link-type { access | trunk | hybrid }
              port access vlan <vlan-id>
              undo port trunk permit vlan { all | <vlan-id> }
              display current-configuration interface <name>
              display lldp neighbor-information list
        """.trimIndent()

        MockSwitchProfile.ZTE_V3 -> """
            Available ZXR10 V3 commands:
              switchvlan-configuration
              interface gei-0/1/1/<port>
              switchport mode { access | trunk }
              switchport access vlan <1-4094>
              show running-config-interface <intf>
              show lldp entry
        """.trimIndent()
    }
}
