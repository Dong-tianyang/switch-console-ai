package com.switchconsole.ai.serial

import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.PromptMode
import com.switchconsole.ai.model.SwitchVendor

/**
 * 多品牌交换机指纹识别与默认命令模板（华为 VRP / 华三 Comware / 中兴 ZXR10 V2 & V3 / 思科 IOS / 锐捷 RGOS）。
 */
object VendorAdapter {

    fun guessVendorFromPrompt(rawPrompt: String): SwitchVendor {
        val p = rawPrompt.trim()
        val upper = p.uppercase()
        return when {
            upper.contains("HUAWEI") -> SwitchVendor.HUAWEI
            upper.contains("H3C") -> SwitchVendor.H3C
            upper.contains("ZXR10") || upper.contains("ZTE") -> {
                if (upper.contains("(CFG)#")) SwitchVendor.ZTE_V2 else SwitchVendor.ZTE_V3
            }
            upper.contains("RUIJIE") || upper.contains("RG-") -> SwitchVendor.RUIJIE
            upper.contains("CISCO") || upper.contains("CATALYST") || upper.contains("NEXUS") -> SwitchVendor.CISCO
            p.startsWith("<") && p.endsWith(">") -> SwitchVendor.HUAWEI
            p.startsWith("[") && p.endsWith("]") -> SwitchVendor.HUAWEI
            else -> SwitchVendor.UNKNOWN
        }
    }

    fun pagingDisableCommands(vendor: SwitchVendor): List<String> = when (vendor) {
        SwitchVendor.HUAWEI -> listOf("screen-length 0 temporary")
        SwitchVendor.H3C -> listOf("screen-length disable", "screen-length 0 temporary")
        SwitchVendor.ZTE_V3, SwitchVendor.ZTE_V2,
        SwitchVendor.CISCO, SwitchVendor.RUIJIE,
        SwitchVendor.GENERIC -> listOf("terminal length 0")
        SwitchVendor.UNKNOWN -> listOf("screen-length 0 temporary", "terminal length 0")
    }

    fun versionCommands(vendor: SwitchVendor): List<String> = when (vendor) {
        SwitchVendor.HUAWEI, SwitchVendor.H3C -> listOf("display version")
        SwitchVendor.ZTE_V3, SwitchVendor.ZTE_V2,
        SwitchVendor.CISCO, SwitchVendor.RUIJIE,
        SwitchVendor.GENERIC -> listOf("show version")
        SwitchVendor.UNKNOWN -> listOf("display version", "show version")
    }

    fun saveCommand(vendor: SwitchVendor): String = when (vendor) {
        SwitchVendor.HUAWEI, SwitchVendor.H3C -> "save force"
        SwitchVendor.ZTE_V2 -> "save"
        SwitchVendor.ZTE_V3, SwitchVendor.RUIJIE -> "write"
        SwitchVendor.CISCO, SwitchVendor.GENERIC, SwitchVendor.UNKNOWN -> "write memory"
    }

    fun runningConfigCommand(vendor: SwitchVendor): String? = when (vendor) {
        SwitchVendor.HUAWEI, SwitchVendor.H3C -> "display current-configuration"
        SwitchVendor.ZTE_V2, SwitchVendor.ZTE_V3, SwitchVendor.CISCO, SwitchVendor.RUIJIE,
        SwitchVendor.GENERIC -> "show running-config"
        SwitchVendor.UNKNOWN -> null
    }

    fun previousViewCommand(vendor: SwitchVendor): String? = when (vendor) {
        SwitchVendor.HUAWEI, SwitchVendor.H3C -> "quit"
        SwitchVendor.ZTE_V2, SwitchVendor.ZTE_V3, SwitchVendor.CISCO, SwitchVendor.RUIJIE,
        SwitchVendor.GENERIC -> "exit"
        SwitchVendor.UNKNOWN -> null
    }

    fun exitToExecCommand(vendor: SwitchVendor, currentMode: PromptMode): String? {
        if (currentMode != PromptMode.CONFIG) return null
        return when (vendor) {
            SwitchVendor.HUAWEI, SwitchVendor.H3C -> "return"
            SwitchVendor.ZTE_V2 -> null // ZTE V2 stays at (cfg)#
            else -> "end"
        }
    }

    fun verifyInterfaceCommands(vendor: SwitchVendor, interfaceName: String): List<String> {
        val lower = interfaceName.lowercase()
        val isUserInterface = lower.contains("console") ||
            Regex("\\bcon\\s*0\\b").containsMatchIn(lower) ||
            lower.contains("user-interface") ||
            lower.contains("vty") ||
            lower.contains("aux")
        if (isUserInterface) {
            return when (vendor) {
                SwitchVendor.HUAWEI -> listOf("display current-configuration section user-interface")
                SwitchVendor.H3C -> listOf("display current-configuration configuration user-interface")
                SwitchVendor.ZTE_V3, SwitchVendor.ZTE_V2 -> listOf("show running-config")
                else -> listOf("show running-config | section line")
            }
        }
        return when (vendor) {
            SwitchVendor.HUAWEI, SwitchVendor.H3C -> listOf(
                "display current-configuration interface $interfaceName",
                "display interface $interfaceName"
            )
            SwitchVendor.ZTE_V3 -> listOf(
                "show running-config-interface $interfaceName",
                "show interface $interfaceName"
            )
            SwitchVendor.ZTE_V2 -> listOf(
                "show running-config",
                "show vlan"
            )
            SwitchVendor.CISCO, SwitchVendor.RUIJIE, SwitchVendor.GENERIC, SwitchVendor.UNKNOWN -> listOf(
                "show running-config interface $interfaceName",
                "show interface $interfaceName"
            )
        }
    }

    fun fingerprint(
        versionOutput: String,
        detectedPrompt: DetectedPrompt?,
        baudRate: Int,
        pagingDisabled: Boolean
    ): DeviceContext {
        val text = AnsiStripper.clean(versionOutput)
        val upper = text.uppercase()
        val promptStr = detectedPrompt?.rawPrompt ?: ""

        val vendor = when {
            upper.contains("H3C") || upper.contains("COMWARE") -> SwitchVendor.H3C
            upper.contains("HUAWEI") || upper.contains("VRP") -> SwitchVendor.HUAWEI
            upper.contains("ZTE") || upper.contains("ZXR10") -> {
                val isV3 = Regex("(SOFTWARE|ROS)[^\\n]*V3\\.", RegexOption.IGNORE_CASE).containsMatchIn(text) ||
                    upper.contains("SWITCHVLAN-CONFIGURATION") ||
                    upper.contains("GEI-0/")
                val isV2 = !isV3 && (
                    Regex("(SOFTWARE|ROS)[^\\n]*V2\\.", RegexOption.IGNORE_CASE).containsMatchIn(text) ||
                        upper.contains("2928") ||
                        upper.contains("2952") ||
                        upper.contains("SET VLAN") ||
                        promptStr.contains("(cfg)#", ignoreCase = true)
                    )
                if (isV2) SwitchVendor.ZTE_V2 else SwitchVendor.ZTE_V3
            }
            upper.contains("RUIJIE") || upper.contains("RGOS") -> SwitchVendor.RUIJIE
            upper.contains("CISCO") || upper.contains("CATALYST") || upper.contains("NX-OS") -> SwitchVendor.CISCO
            else -> guessVendorFromPrompt(promptStr).takeIf { it != SwitchVendor.UNKNOWN } ?: SwitchVendor.GENERIC
        }

        val model = extractModel(text, vendor)
        val osVersion = extractOsVersion(text, vendor)

        return DeviceContext(
            vendor = vendor,
            model = model,
            osVersion = osVersion,
            hostname = detectedPrompt?.hostname ?: "",
            promptMode = detectedPrompt?.mode ?: PromptMode.UNKNOWN,
            rawPrompt = promptStr,
            rawVersionOutput = text.take(1500),
            detectedBaudRate = baudRate,
            pagingDisabled = pagingDisabled
        )
    }

    private fun extractModel(text: String, vendor: SwitchVendor): String {
        val patterns = when (vendor) {
            SwitchVendor.HUAWEI -> listOf(
                Regex("HUAWEI\\s+([A-Z]+[0-9][A-Z0-9-]*)", RegexOption.IGNORE_CASE),
                Regex("\\((S\\d{4}[A-Z0-9-]*)\\s+V\\d+", RegexOption.IGNORE_CASE)
            )
            SwitchVendor.H3C -> listOf(
                Regex("H3C\\s+(S\\d+[A-Z0-9-]+)", RegexOption.IGNORE_CASE)
            )
            SwitchVendor.ZTE_V3, SwitchVendor.ZTE_V2 -> listOf(
                Regex("ZXR10\\s+(\\d[A-Z0-9-]+)", RegexOption.IGNORE_CASE),
                Regex("Mainboard\\s*:\\s*([A-Z0-9-]+)", RegexOption.IGNORE_CASE)
            )
            SwitchVendor.CISCO -> listOf(
                Regex("Model Number\\s*:\\s*([A-Z0-9-]+)", RegexOption.IGNORE_CASE),
                Regex("cisco\\s+(C\\d+[A-Z0-9-]+|WS-C\\d+[A-Z0-9-]+|N\\dK-[A-Z0-9-]+)", RegexOption.IGNORE_CASE)
            )
            SwitchVendor.RUIJIE -> listOf(
                Regex("(RG-[A-Z0-9-]+)", RegexOption.IGNORE_CASE)
            )
            else -> listOf(
                Regex("Model\\s*[:=]\\s*([A-Z0-9-]+)", RegexOption.IGNORE_CASE)
            )
        }
        for (p in patterns) {
            p.find(text)?.groupValues?.getOrNull(1)?.let { if (it.isNotBlank()) return it }
        }
        return "通用交换机"
    }

    private fun extractOsVersion(text: String, vendor: SwitchVendor): String {
        val patterns = when (vendor) {
            SwitchVendor.HUAWEI -> listOf(Regex("(V\\d+R\\d+C\\d+[A-Z0-9]*)", RegexOption.IGNORE_CASE))
            SwitchVendor.H3C -> listOf(Regex("Version\\s+([0-9.]+(?:,\\s*Release\\s+[A-Z0-9]+)?)", RegexOption.IGNORE_CASE))
            SwitchVendor.ZTE_V3, SwitchVendor.ZTE_V2 -> listOf(Regex("Version\\s*[: ]*(V[0-9.A-Z]+)", RegexOption.IGNORE_CASE))
            SwitchVendor.CISCO -> listOf(Regex("Version\\s+([0-9.()A-Za-z]+)", RegexOption.IGNORE_CASE))
            SwitchVendor.RUIJIE -> listOf(Regex("(RGOS\\s+[0-9.()A-Za-z]+)", RegexOption.IGNORE_CASE))
            else -> listOf(Regex("Version\\s*[: ]*([0-9.A-Za-z-]+)", RegexOption.IGNORE_CASE))
        }
        for (p in patterns) {
            p.find(text)?.groupValues?.getOrNull(1)?.let { if (it.isNotBlank()) return it.trim() }
        }
        return "未知版本"
    }
}
