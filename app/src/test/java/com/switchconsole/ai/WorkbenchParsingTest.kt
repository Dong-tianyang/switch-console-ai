package com.switchconsole.ai

import com.switchconsole.ai.model.PromptMode
import com.switchconsole.ai.serial.ConsoleOutput
import com.switchconsole.ai.serial.PromptDetector
import com.switchconsole.ai.serial.parsePortStatus
import org.junit.Assert.*
import org.junit.Test

class WorkbenchParsingTest {
    @Test fun parsesVrpAndCiscoStatusWithoutCountingHeadings() {
        val vrp = parsePortStatus("""
            Interface             PHY   Protocol
            GE0/0/1               up    down
            GigabitEthernet0/0/2 *down down
            XGigabitEthernet0/0/24 up   up
        """.trimIndent())
        assertEquals(3, vrp.size)
        assertEquals(listOf("XGigabitEthernet0/0/24"), vrp.filter { it.online }.map { it.name })
        val ios = parsePortStatus("""
            Port      Name             Status       Vlan       Duplex  Speed Type
            Gi1/0/1   Office LAN       connected    30         full    1000 1000BaseTX
            Gi1/0/2                    notconnect   10         auto    auto 1000BaseTX
        """.trimIndent())
        assertEquals(2, ios.size)
        assertEquals(1, ios.count { it.online })
    }

    @Test fun configurationDiffUsesOnlyTheRequestedInterface() {
        val input = """
            display current-configuration interface GE0/0/1
            interface GigabitEthernet0/0/1
             description office
             port default vlan 30
            #
            interface GigabitEthernet0/0/2
             port default vlan 10
            #
            <HUAWEI>
        """.trimIndent()
        assertEquals("interface GigabitEthernet0/0/1\n description office\n port default vlan 30",
            ConsoleOutput.interfaceConfiguration(input, "GE0/0/1"))
        assertNull(ConsoleOutput.interfaceConfiguration(input, "GE0/0/3"))
    }

    @Test fun detectsConfirmationWithVendorWhitespace() {
        assertEquals(PromptMode.CONFIRM_PROMPT, PromptDetector.detect("Continue? [Y/ N]")?.mode)
    }
}
