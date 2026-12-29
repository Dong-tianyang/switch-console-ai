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
 * 内置多品牌真实语法仿真交换机，支持无硬件离线开发与验收测试：
 * - 华为 VRP (含 Trunk 转 Access 冲突报错、--More-- 分页、LLDP 核心上联邻居)
 * - 华三 Comware V7
 * - 中兴 ZXR10 V3 (switchvlan-configuration / gei-0/1/1/1)
 * - 中兴 ZXR10 V2 (老式 set vlan / set port)
 * - 思科 Catalyst IOS-XE
 * - 锐捷 RGOS
 */
class MockSwitchTransport(
    val profile: MockSwitchProfile = MockSwitchProfile.HUAWEI_VRP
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
    private var configMode: String = "EXEC" // EXEC, SYS, INTF, VLAN, SWITCHVLAN
    private var activeInterface: String? = null
    private var currentBaud = 9600

    init {
        initProfileState()
    }

    private fun initProfileState() {
        ports.clear()
        vlans.clear()
        vlans.addAll(listOf(1, 10, 30)) // Intentionally omit VLAN 20 to test auto-creation!
        pagingDisabled = false
        configMode = "EXEC"
        activeInterface = null

        when (profile) {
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
                    description = "UPLINK-ZTE-CORE",
                    lldpNeighbor = "ZXR10-8905E-CORE",
                    lldpRemotePort = "xgei-0/2/0/1"
                )
            }

            MockSwitchProfile.ZTE_V2 -> {
                ports["port 1"] = MockPort(
                    name = "port 1",
                    shortId = "1",
                    linkType = "access",
                    pvid = 10,
                    description = "PC-01",
                    macList = listOf("00e0-4c00-1101 (VLAN 10)")
                )
                ports["port 2"] = MockPort(
                    name = "port 2",
                    shortId = "2",
                    linkType = "access",
                    pvid = 30,
                    description = "PC-02"
                )
                ports["port 24"] = MockPort(
                    name = "port 24",
                    shortId = "24",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(1, 10, 30),
                    description = "UPLINK-SWITCH",
                    lldpNeighbor = "ZXR10-5928-AGG",
                    lldpRemotePort = "gei_1/24"
                )
            }

            MockSwitchProfile.CISCO_IOS -> {
                ports["GigabitEthernet1/0/1"] = MockPort(
                    name = "GigabitEthernet1/0/1",
                    shortId = "1/0/1",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "Access-Port-1",
                    macList = listOf("0050.56c0.0001 (VLAN 10)")
                )
                ports["GigabitEthernet1/0/2"] = MockPort(
                    name = "GigabitEthernet1/0/2",
                    shortId = "1/0/2",
                    linkType = "access",
                    pvid = 10,
                    description = "VoIP-Phone"
                )
                ports["GigabitEthernet1/0/24"] = MockPort(
                    name = "GigabitEthernet1/0/24",
                    shortId = "1/0/24",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "UPLINK-C9500",
                    lldpNeighbor = "Core-C9500-01",
                    lldpRemotePort = "TwentyFiveGigE1/0/1"
                )
            }

            MockSwitchProfile.RUIJIE_RGOS -> {
                ports["GigabitEthernet 0/1"] = MockPort(
                    name = "GigabitEthernet 0/1",
                    shortId = "0/1",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "User-Port-01",
                    macList = listOf("00d0.f8aa.0101 (VLAN 10)")
                )
                ports["GigabitEthernet 0/24"] = MockPort(
                    name = "GigabitEthernet 0/24",
                    shortId = "0/24",
                    linkType = "trunk",
                    pvid = 1,
                    trunkVlans = mutableSetOf(10, 30),
                    description = "UPLINK-RG-N18000",
                    lldpNeighbor = "RG-N18010-CORE",
                    lldpRemotePort = "TenGigabitEthernet 1/1/1"
                )
            }
        }
    }

    private fun currentPrompt(): String = when (profile) {
        MockSwitchProfile.HUAWEI_VRP -> when (configMode) {
            "SYS" -> "[HUAWEI-S5735]"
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

        MockSwitchProfile.ZTE_V3 -> when (configMode) {
            "SYS" -> "ZXR10-5950(config)#"
            "SWITCHVLAN" -> "ZXR10-5950(config-swvlan)#"
            "INTF" -> "ZXR10-5950(config-swvlan-if-${activeInterface ?: "gei-0/1/1/1"})#"
            "VLAN" -> "ZXR10-5950(config-vlan)#"
            else -> "ZXR10-5950#"
        }

        MockSwitchProfile.ZTE_V2 -> "ZXR10-2928E(cfg)#"

        MockSwitchProfile.CISCO_IOS -> when (configMode) {
            "SYS" -> "Switch-C9200L(config)#"
            "INTF" -> "Switch-C9200L(config-if)#"
            "VLAN" -> "Switch-C9200L(config-vlan)#"
            else -> "Switch-C9200L#"
        }

        MockSwitchProfile.RUIJIE_RGOS -> when (configMode) {
            "SYS" -> "Ruijie-S2910(config)#"
            "INTF" -> "Ruijie-S2910(config-if-GigabitEthernet 0/1)#"
            "VLAN" -> "Ruijie-S2910(config-vlan)#"
            else -> "Ruijie-S2910#"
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
                // Ctrl+C
                ch.code == 3 -> {
                    inputBuffer.clear()
                    pendingPagedOutput = emptyList()
                    waitingSaveConfirm = false
                    emitText("^C\r\n${currentPrompt()}")
                }
                // Space during --More-- pagination
                ch == ' ' && pendingPagedOutput.isNotEmpty() -> {
                    emitNextPage()
                }
                ch == '?' -> {
                    val partial = inputBuffer.toString()
                    inputBuffer.clear()
                    emitText("$partial?\r\n${buildHelpOutput(partial)}\r\n${currentPrompt()}")
                }
                ch == '\r' || ch == '\n' -> {
                    if (ch == '\n' && inputBuffer.isEmpty()) {
                        // Avoid double-triggering on \r\n when \r already executed
                        continue
                    }
                    val line = inputBuffer.toString().trim()
                    inputBuffer.clear()
                    handleCommand(line)
                }
                else -> {
                    inputBuffer.append(ch)
                }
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

        // Disable paging
        if (lower.startsWith("screen-length 0") || lower == "screen-length disable" || lower.startsWith("terminal length 0")) {
            pagingDisabled = true
            emitText("$cmd\r\nInfo: Screen length set to 0 (pagination disabled).\r\n${currentPrompt()}")
            return
        }

        // Version
        if (lower == "display version" || lower == "dis ver" || lower == "show version" || lower == "sh ver") {
            emitWithOptionalPaging(cmd, buildVersionOutput())
            return
        }

        // Save
        if (lower == "save" || lower == "save force") {
            if (lower == "save force") {
                emitText("$cmd\r\nConfiguration saved successfully.\r\n${currentPrompt()}")
            } else {
                waitingSaveConfirm = true
                emitText("$cmd\r\nThe current configuration will be written to the device. Are you sure to continue?[Y/N]")
            }
            return
        }
        if (lower == "write" || lower == "write memory" || lower == "copy running-config startup-config") {
            emitText("$cmd\r\nBuilding configuration...\r\n[OK]\r\n${currentPrompt()}")
            return
        }

        // Return / end / quit / exit
        if (lower == "return" || lower == "end") {
            configMode = "EXEC"
            activeInterface = null
            emitText("$cmd\r\n${currentPrompt()}")
            return
        }
        if (lower == "quit" || lower == "exit") {
            configMode = when (configMode) {
                "INTF" -> if (profile == MockSwitchProfile.ZTE_V3) "SWITCHVLAN" else "SYS"
                "SWITCHVLAN", "VLAN" -> "SYS"
                "SYS" -> "EXEC"
                else -> "EXEC"
            }
            if (configMode != "INTF") activeInterface = null
            emitText("$cmd\r\n${currentPrompt()}")
            return
        }

        // Enter config mode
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

        // Display / Show queries
        if (lower.startsWith("display ") || lower.startsWith("dis ") || lower.startsWith("show ") || lower.startsWith("sh ")) {
            val out = handleShowOrDisplay(cmd, lower)
            emitWithOptionalPaging(cmd, out)
            return
        }

        // ZTE V2 legacy flat commands
        if (profile == MockSwitchProfile.ZTE_V2) {
            val out = handleZteV2Config(cmd, lower)
            emitText("$cmd\r\n$out\r\n${currentPrompt()}")
            return
        }

        // VLAN creation
        val vlanMatch = Regex("^vlan\\s+(\\d+)$").find(lower)
        if (vlanMatch != null && (configMode == "SYS" || configMode == "VLAN" || configMode == "INTF")) {
            val vid = vlanMatch.groupValues[1].toInt()
            vlans.add(vid)
            configMode = "VLAN"
            emitText("$cmd\r\nInfo: VLAN $vid created/entered.\r\n${currentPrompt()}")
            return
        }

        // Interface enter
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

        // Interface configuration commands
        if (configMode == "INTF" && activeInterface != null) {
            val port = ports[activeInterface]!!
            val response = handleInterfaceCommand(port, cmd, lower)
            emitText("$cmd\r\n$response\r\n${currentPrompt()}")
            return
        }

        emitText("$cmd\r\n% Unrecognized command found at '^' position: $cmd\r\n${currentPrompt()}")
    }

    private fun handleZteV2Config(cmd: String, lower: String): String {
        val createVlan = Regex("^create vlan\\s+(\\d+)").find(lower)
        if (createVlan != null) {
            val vid = createVlan.groupValues[1].toInt()
            vlans.add(vid)
            return "VLAN $vid created."
        }
        val setVlanEnable = Regex("^set vlan\\s+(\\d+)\\s+enable").find(lower)
        if (setVlanEnable != null) {
            val vid = setVlanEnable.groupValues[1].toInt()
            vlans.add(vid)
            return "VLAN $vid enabled."
        }
        val setVlanAdd = Regex("^set vlan\\s+(\\d+)\\s+add port\\s+(\\d+)\\s*(untag|tag)?").find(lower)
        if (setVlanAdd != null) {
            val vid = setVlanAdd.groupValues[1].toInt()
            val pNum = setVlanAdd.groupValues[2]
            val mode = setVlanAdd.groupValues[3]
            if (vid !in vlans) return "Error: VLAN $vid does not exist."
            val port = ports["port $pNum"] ?: return "Error: Invalid port $pNum."
            if (mode == "tag") {
                port.linkType = "trunk"
                port.trunkVlans.add(vid)
            } else {
                port.linkType = "access"
                port.pvid = vid
            }
            return "Success: port $pNum added to VLAN $vid (${mode.ifBlank { "untag" }})."
        }
        val setPvid = Regex("^set port\\s+(\\d+)\\s+pvid\\s+(\\d+)").find(lower)
        if (setPvid != null) {
            val pNum = setPvid.groupValues[1]
            val vid = setPvid.groupValues[2].toInt()
            if (vid !in vlans) return "Error: VLAN $vid does not exist."
            val port = ports["port $pNum"] ?: return "Error: Invalid port $pNum."
            port.pvid = vid
            port.linkType = "access"
            return "Success: port $pNum PVID set to $vid."
        }
        return "% Error: Invalid ZTE V2 command '$cmd'."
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
                        if (lower.contains("all")) {
                            port.trunkVlans.clear()
                        } else {
                            Regex("\\d+").findAll(lower).forEach { port.trunkVlans.remove(it.value.toInt()) }
                        }
                        "Info: Removed trunk allowed VLANs on ${port.name}."
                    }
                    lower.startsWith("port trunk allow-pass vlan") -> {
                        if (lower.contains("all")) {
                            port.trunkVlans.addAll(vlans)
                        } else {
                            Regex("\\d+").findAll(lower).forEach { port.trunkVlans.add(it.value.toInt()) }
                        }
                        "Info: Updated trunk allowed VLANs."
                    }
                    lower.startsWith("port default vlan ") -> {
                        val vid = Regex("\\d+").find(lower)?.value?.toInt() ?: 1
                        if (vid !in vlans) {
                            "Error: The VLAN $vid does not exist."
                        } else {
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

            MockSwitchProfile.CISCO_IOS, MockSwitchProfile.RUIJIE_RGOS -> {
                when {
                    lower == "switchport mode access" -> {
                        port.linkType = "access"
                        port.trunkVlans.clear()
                        "OK."
                    }
                    lower == "switchport mode trunk" -> {
                        port.linkType = "trunk"
                        "OK."
                    }
                    lower.startsWith("switchport access vlan ") -> {
                        val vid = Regex("\\d+").find(lower)?.value?.toInt() ?: 1
                        if (vid !in vlans) {
                            vlans.add(vid)
                            port.pvid = vid
                            "% Access VLAN does not exist. Creating vlan $vid"
                        } else {
                            port.pvid = vid
                            "OK."
                        }
                    }
                    lower.startsWith("no switchport trunk allowed vlan") -> {
                        port.trunkVlans.clear()
                        "OK."
                    }
                    lower.startsWith("switchport trunk allowed vlan") -> {
                        Regex("\\d+").findAll(lower).forEach { port.trunkVlans.add(it.value.toInt()) }
                        "OK."
                    }
                    lower.startsWith("description ") -> {
                        port.description = cmd.substringAfter(" ").trim()
                        "OK."
                    }
                    else -> "% Invalid input detected at '^' marker: $cmd"
                }
            }

            MockSwitchProfile.ZTE_V2 -> "OK."
        }
    }

    private fun handleShowOrDisplay(cmd: String, lower: String): String {
        return when {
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
        // Match trailing port index like 1/0/1 -> 0/0/1 when user says "1/0/1" on a 0/0/1 switch if exact not found
        val lastNum = clean.substringAfterLast("/").takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        if (lastNum != null) {
            ports.values.firstOrNull { it.shortId.endsWith("/$lastNum") || it.shortId == lastNum }?.let { return it }
        }
        return null
    }

    private fun buildVersionOutput(): String = when (profile) {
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

        MockSwitchProfile.ZTE_V2 -> """
            ZTE ZXR10 2928E Ethernet Switch
            ROS Software Version: V2.05.11B18 (Legacy V2 CLI)
            Copyright (c) 2001-2019 ZTE Corporation
            System uptime is 120 days, 8 hours, 40 minutes
            Hardware Version: V1.0
            CLI syntax: set vlan / set port
            Port range: port 1 - port 24
            Memory: 128 MB
            Flash: 32 MB
            Status: Normal
            Fan: OK
        """.trimIndent()

        MockSwitchProfile.CISCO_IOS -> """
            Cisco IOS XE Software, Version 17.06.05
            Cisco IOS Software [Bengaluru], Catalyst L3 Switch Software (CAT9K_LITE_IOSXE), Version 17.6.5
            cisco C9200L-24P-4G (ARM64) processor with 1048576K bytes of memory.
            Switch-C9200L uptime is 29 days, 14 hours, 5 minutes
            Model Number : C9200L-24P-4G
            System Serial Number : JAE26120ABC
            Base Ethernet MAC Address : 00:50:56:AA:BB:CC
            Configuration register is 0x102
            Smart Licensing Status: Registered
            Switch Ports Model SW Version
            * 1 28 C9200L-24P-4G 17.6.5
        """.trimIndent()

        MockSwitchProfile.RUIJIE_RGOS -> """
            System description      : Ruijie 10G Ethernet Switch(RG-S2910-24GT4XS-E) By Ruijie Networks
            System start time       : 2026-10-01 08:00:00
            System uptime           : 89:00:53:12
            System hardware version : 1.30
            System software version : RGOS 11.4(1)B70P2
            System PATCH number     : NA
            System serial number    : G1Q928000123
            System boot version     : 1.2.28
            Module information: Slot 0 RG-S2910-24GT4XS-E
            Memory: 512M
            Flash: 128M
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

        MockSwitchProfile.ZTE_V2 -> buildString {
            appendLine("! ZTE V2 config for ${p.name}")
            if (p.linkType == "access") {
                appendLine("set vlan ${p.pvid} add ${p.name} untag")
                append("set ${p.name} pvid ${p.pvid}")
            } else {
                p.trunkVlans.sorted().forEach { v ->
                    appendLine("set vlan $v add ${p.name} tag")
                }
                append("set ${p.name} pvid ${p.pvid}")
            }
        }

        MockSwitchProfile.CISCO_IOS, MockSwitchProfile.RUIJIE_RGOS -> buildString {
            appendLine("interface ${p.name}")
            if (p.description.isNotBlank()) appendLine(" description ${p.description}")
            appendLine(" switchport mode ${p.linkType}")
            if (p.linkType == "access") {
                appendLine(" switchport access vlan ${p.pvid}")
            } else {
                appendLine(" switchport trunk allowed vlan ${p.trunkVlans.sorted().joinToString(",")}")
            }
            append("end")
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

        MockSwitchProfile.ZTE_V3 -> """
            Available ZXR10 V3 commands:
              switchvlan-configuration
              interface gei-0/1/1/<port>
              switchport mode { access | trunk }
              switchport access vlan <1-4094>
              show running-config-interface <intf>
              show lldp entry
        """.trimIndent()

        MockSwitchProfile.ZTE_V2 -> """
            Available ZXR10 V2 commands:
              create vlan <vlan-id>
              set vlan <vlan-id> enable
              set vlan <vlan-id> add port <port-id> { untag | tag }
              set port <port-id> pvid <vlan-id>
              show vlan
              show running-config
        """.trimIndent()

        else -> """
            Available commands for '$partial':
              switchport mode { access | trunk }
              switchport access vlan <1-4094>
              show interfaces status
              show running-config interface <intf>
              show lldp neighbors
        """.trimIndent()
    }
}
