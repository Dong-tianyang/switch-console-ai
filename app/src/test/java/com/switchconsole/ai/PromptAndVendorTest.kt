package com.switchconsole.ai

import com.switchconsole.ai.model.PromptMode
import com.switchconsole.ai.model.SwitchVendor
import com.switchconsole.ai.serial.PromptDetector
import com.switchconsole.ai.serial.VendorAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptAndVendorTest {

    @Test
    fun detectsMultiVendorPromptsAndErrors() {
        val hw = PromptDetector.detect("Info: ok\n<HUAWEI-S5735>")
        assertEquals(PromptMode.USER_EXEC, hw?.mode)
        assertEquals("HUAWEI-S5735", hw?.hostname)

        val hwCfg = PromptDetector.detect("[HUAWEI-S5735-GigabitEthernet0/0/1]")
        assertEquals(PromptMode.CONFIG, hwCfg?.mode)

        val hwV8 = PromptDetector.detect("[*HUAWEI-ui-console0]")
        assertEquals(PromptMode.CONFIG, hwV8?.mode)

        val confirm = PromptDetector.detect("Warning: Changing authentication mode to none is insecure. Continue? [Y/N]:")
        assertEquals(PromptMode.CONFIRM_PROMPT, confirm?.mode)

        val consoleVerify = VendorAdapter.verifyInterfaceCommands(SwitchVendor.HUAWEI, "Console 0")
        assertEquals(listOf("display current-configuration section user-interface"), consoleVerify)
        assertFalse(PromptDetector.isCommandReadyPrompt(PromptMode.PASSWORD))
        assertFalse(PromptDetector.isCommandReadyPrompt(PromptMode.LOGIN))
        assertTrue(PromptDetector.isCommandReadyPrompt(PromptMode.USER_EXEC))

        val zteV3 = PromptDetector.detect("ZXR10-5950(config-swvlan)#")
        assertEquals(PromptMode.CONFIG, zteV3?.mode)

        val zteV2 = PromptDetector.detect("ZXR10-2928E(cfg)#")
        assertEquals(PromptMode.CONFIG, zteV2?.mode)

        assertTrue(PromptDetector.isMorePager("line1\n  ---- More ---- "))
        assertNotNull(PromptDetector.detectCliError("Error: Please renew the default configurations."))
        assertNotNull(PromptDetector.detectCliError("% Invalid input detected at '^' marker."))
        assertNull(PromptDetector.detectCliError("Info: Port GigabitEthernet0/0/1 link-type changed to access."))
    }

    @Test
    fun fingerprintsZteV2VsZteV3AndMajorVendors() {
        val zteV3Ctx = VendorAdapter.fingerprint(
            versionOutput = "ZTE ZXR10 ROS Software, Version V3.00.20 (5950-36TM-H)\nZXR10 5950-36TM-H Switch",
            detectedPrompt = PromptDetector.detect("ZXR10-5950#"),
            baudRate = 9600,
            pagingDisabled = true
        )
        assertEquals(SwitchVendor.ZTE_V3, zteV3Ctx.vendor)
        assertEquals("5950-36TM-H", zteV3Ctx.model)

        val zteV2Ctx = VendorAdapter.fingerprint(
            versionOutput = "ZTE ZXR10 2928E Ethernet Switch\nROS Software Version: V2.05.11B18",
            detectedPrompt = PromptDetector.detect("ZXR10-2928E(cfg)#"),
            baudRate = 9600,
            pagingDisabled = true
        )
        assertEquals(SwitchVendor.ZTE_V2, zteV2Ctx.vendor)
        assertEquals("2928E", zteV2Ctx.model)

        val hwCtx = VendorAdapter.fingerprint(
            versionOutput = "VRP (R) software, Version 5.170 (S5735 V200R021C00SPC100)\nHUAWEI S5735-L24T4S-A Routing Switch",
            detectedPrompt = PromptDetector.detect("<HUAWEI-S5735>"),
            baudRate = 9600,
            pagingDisabled = true
        )
        assertEquals(SwitchVendor.HUAWEI, hwCtx.vendor)
        assertEquals("S5735-L24T4S-A", hwCtx.model)

        val h3cCtx = VendorAdapter.fingerprint(
            versionOutput = "H3C Comware Software, Version 7.1.070, Release 6326P03\nH3C S5130S-28P-EI uptime",
            detectedPrompt = PromptDetector.detect("<H3C-S5130S>"),
            baudRate = 9600,
            pagingDisabled = true
        )
        assertEquals(SwitchVendor.H3C, h3cCtx.vendor)
        assertEquals("S5130S-28P-EI", h3cCtx.model)
    }

    @Test
    fun identifiesFtdiFt232rAndCommonUsbChips() {
        val ft232r = com.switchconsole.ai.transport.UsbSerialTransport.identifyChipLabel(0x0403, 0x6001, "FtdiSerialDriver")
        assertTrue(ft232r.contains("FT232R"))
        val ch340 = com.switchconsole.ai.transport.UsbSerialTransport.identifyChipLabel(0x1A86, 0x7523, "Ch34xSerialDriver")
        assertTrue(ch340.contains("CH340"))
        val cp2102 = com.switchconsole.ai.transport.UsbSerialTransport.identifyChipLabel(0x10C4, 0xEA60, "Cp21xxSerialDriver")
        assertTrue(cp2102.contains("CP2102"))
    }
}
