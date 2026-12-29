package com.switchconsole.ai

import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.safety.SafetyGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyGuardTest {

    @Test
    fun blocksHighRiskVoiceIntents() {
        assertFalse(SafetyGuard.checkVoiceIntent("重启交换机").allowed)
        assertFalse(SafetyGuard.checkVoiceIntent("帮我恢复出厂设置").allowed)
        assertFalse(SafetyGuard.checkVoiceIntent("删除所有vlan").allowed)
        assertFalse(SafetyGuard.checkVoiceIntent("批量关闭所有端口").allowed)
        assertTrue(SafetyGuard.checkVoiceIntent("将 1/0/1 端口改成 access，vlan 20").allowed)
    }

    @Test
    fun blocksDangerousCliCommandsInHardBlacklist() {
        val dangerousSets = listOf(
            listOf("reboot"),
            listOf("reload"),
            listOf("reset saved-configuration"),
            listOf("erase startup-config"),
            listOf("format flash:"),
            listOf("system-view", "undo vlan 20"),
            listOf("configure terminal", "no vlan 20"),
            listOf("system-view", "interface g0/0/1", "shutdown", "interface g0/0/2", "shutdown"),
            listOf("configure terminal", "interface range Gi1/0/1-24", "shutdown")
        )
        dangerousSets.forEach { cmds ->
            val res = SafetyGuard.validateConfigCommands(cmds)
            assertFalse("Expected blocked: $cmds", res.allowed)
        }
    }

    @Test
    fun allowsNormalPortConfigCommands() {
        val safeCmds = listOf(
            "system-view",
            "vlan 20",
            "quit",
            "interface GigabitEthernet0/0/1",
            "undo port trunk allow-pass vlan all",
            "port link-type access",
            "port default vlan 20",
            "return"
        )
        assertTrue(SafetyGuard.validateConfigCommands(safeCmds).allowed)
    }

    @Test
    fun enforcesReadOnlyWhitelistDuringRecon() {
        assertTrue(SafetyGuard.validateReadOnlyCommand("display interface brief").allowed)
        assertTrue(SafetyGuard.validateReadOnlyCommand("show running-config-interface gei-0/1/1/1").allowed)
        assertTrue(SafetyGuard.validateReadOnlyCommand("port link-type ?").allowed)

        assertFalse(SafetyGuard.validateReadOnlyCommand("system-view").allowed)
        assertFalse(SafetyGuard.validateReadOnlyCommand("undo port trunk allow-pass vlan all").allowed)
        assertFalse(SafetyGuard.validateReadOnlyCommand("reboot").allowed)
        assertFalse(SafetyGuard.validateReadOnlyCommand("display vlan; reboot").allowed)
    }

    @Test
    fun detectsLldpUplinkAndApNeighbors() {
        val coreOutput = """
            Local Intf                 Neighbor Device            Neighbor Intf
            GigabitEthernet0/0/24      CORE-S7706-01              XGigabitEthernet1/0/1
        """.trimIndent()
        val critical = SafetyGuard.analyzeLldpRisk("GigabitEthernet0/0/24", coreOutput)
        assertEquals(LldpRiskLevel.CRITICAL, critical.level)

        val apOutput = """
            Local Intf                 Neighbor Device            Neighbor Intf
            GigabitEthernet1/0/2       H3C-WA6320-AP03            GE0/0/1
        """.trimIndent()
        val caution = SafetyGuard.analyzeLldpRisk("GigabitEthernet1/0/2", apOutput)
        assertEquals(LldpRiskLevel.CAUTION, caution.level)

        val none = SafetyGuard.analyzeLldpRisk("GigabitEthernet0/0/1", coreOutput)
        assertEquals(LldpRiskLevel.NONE, none.level)
    }
}
