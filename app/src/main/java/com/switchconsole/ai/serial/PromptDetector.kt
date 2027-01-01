package com.switchconsole.ai.serial

import com.switchconsole.ai.model.PromptMode

data class DetectedPrompt(
    val mode: PromptMode,
    val hostname: String,
    val rawPrompt: String
)

/**
 * 多品牌交换机提示符与 CLI 报错检测器。
 * 覆盖华为/华三 (<HUAWEI> / [HUAWEI])、中兴 (ZXR10> / ZXR10# / ZXR10(config)# / ZXR10(cfg)#)、
 * 思科 (Switch> / Switch# / Switch(config-if)#)、锐捷 (Ruijie# / Ruijie(config)#) 以及分页/登录提示。
 */
object PromptDetector {

    private val PAGER_REGEX = Regex(
        "(----\\s*More\\s*----|--More--|<---\\s*More\\s*--->|\\[More\\]|Press any key to continue)",
        RegexOption.IGNORE_CASE
    )
    private val CONFIRM_REGEX = Regex(
        "(\\[\\s*Y\\s*/\\s*N\\s*\\]|\\(y/n\\)|Are you sure|Continue\\?\\s*\\[)",
        RegexOption.IGNORE_CASE
    )
    private val LOGIN_REGEX = Regex(
        "(Username|Login|User name)\\s*:\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val PASSWORD_REGEX = Regex(
        "Password\\s*:\\s*$",
        RegexOption.IGNORE_CASE
    )

    // <HUAWEI> or <H3C-S5130S>
    private val VRP_USER_REGEX = Regex("^<([A-Za-z0-9_.-]{1,48})>\\s*$")
    // [HUAWEI] or [HUAWEI-GigabitEthernet0/0/1] or [~HUAWEI] or [*HUAWEI-ui-console0]
    private val VRP_CONFIG_REGEX = Regex("^\\[[~*]?([A-Za-z0-9_./:-]{1,64})]\\s*$")
    // ZXR10(config)# or Switch(config-if)# or ZXR10-2928E(cfg)#
    private val CISCO_CONFIG_REGEX = Regex("^([A-Za-z0-9_.-]{1,48})\\([^)]{1,48}\\)#\\s*$")
    // Switch# or ZXR10-5950# or Ruijie#
    private val CISCO_PRIV_REGEX = Regex("^([A-Za-z0-9_.-]{1,48})#\\s*$")
    // Switch> or ZXR10> or Ruijie>
    private val CISCO_USER_REGEX = Regex("^([A-Za-z0-9_.-]{1,48})>\\s*$")

    private val CLI_ERROR_PATTERNS = listOf(
        Regex("(^|\\n)\\s*%\\s*(Invalid|Error|Incomplete|Ambiguous|Unrecognized|Unknown|Bad|Failed|Conflict|Cannot|Not)", RegexOption.IGNORE_CASE),
        Regex("(^|\\n)\\s*Error\\s*:", RegexOption.IGNORE_CASE),
        Regex("(^|\\n)\\s*%Error\\s*:", RegexOption.IGNORE_CASE),
        Regex("Unrecognized command", RegexOption.IGNORE_CASE),
        Regex("Unknown command", RegexOption.IGNORE_CASE),
        Regex("Invalid input detected", RegexOption.IGNORE_CASE),
        Regex("Incomplete command", RegexOption.IGNORE_CASE),
        Regex("Ambiguous command", RegexOption.IGNORE_CASE),
        Regex("Wrong parameter found", RegexOption.IGNORE_CASE),
        Regex("Too many parameters", RegexOption.IGNORE_CASE),
        Regex("Syntax error", RegexOption.IGNORE_CASE),
        Regex("Please renew the default configurations", RegexOption.IGNORE_CASE),
        Regex("Please remove permitted VLANs", RegexOption.IGNORE_CASE),
        Regex("VLAN \\d+ does not exist", RegexOption.IGNORE_CASE),
        Regex("The VLAN \\d+ does not exist", RegexOption.IGNORE_CASE),
        Regex("VLAN \\d+ not created", RegexOption.IGNORE_CASE),
        Regex("Command cannot be executed", RegexOption.IGNORE_CASE),
        Regex("Permission denied", RegexOption.IGNORE_CASE),
        Regex("Authorization failed", RegexOption.IGNORE_CASE)
    )

    fun isMorePager(text: String): Boolean {
        val tail = text.takeLast(160)
        return PAGER_REGEX.containsMatchIn(tail)
    }

    fun detect(text: String): DetectedPrompt? {
        val cleaned = AnsiStripper.clean(text)
        val tailLines = cleaned.lines().reversed().firstOrNull { it.isNotBlank() }?.trim() ?: return null

        if (tailLines.contains("Please Press ENTER", true) || tailLines.contains("con0 is available", true)) {
            return DetectedPrompt(PromptMode.LOGIN, "", tailLines)
        }
        if (tailLines.contains("Please input the file name", true) || tailLines.endsWith("[vrpcfg.zip]:", true)) {
            return DetectedPrompt(PromptMode.UNKNOWN, "", tailLines)
        }
        if (PAGER_REGEX.containsMatchIn(tailLines)) {
            return DetectedPrompt(PromptMode.MORE_PAGER, "", tailLines)
        }
        if (CONFIRM_REGEX.containsMatchIn(tailLines)) {
            return DetectedPrompt(PromptMode.CONFIRM_PROMPT, "", tailLines)
        }
        if (PASSWORD_REGEX.containsMatchIn(tailLines)) {
            return DetectedPrompt(PromptMode.PASSWORD, "", tailLines)
        }
        if (LOGIN_REGEX.containsMatchIn(tailLines)) {
            return DetectedPrompt(PromptMode.LOGIN, "", tailLines)
        }

        VRP_USER_REGEX.matchEntire(tailLines)?.let { m ->
            return DetectedPrompt(PromptMode.USER_EXEC, m.groupValues[1], tailLines)
        }
        VRP_CONFIG_REGEX.matchEntire(tailLines)?.let { m ->
            val host = m.groupValues[1].substringBefore("-")
            return DetectedPrompt(PromptMode.CONFIG, host, tailLines)
        }
        CISCO_CONFIG_REGEX.matchEntire(tailLines)?.let { m ->
            return DetectedPrompt(PromptMode.CONFIG, m.groupValues[1], tailLines)
        }
        CISCO_PRIV_REGEX.matchEntire(tailLines)?.let { m ->
            return DetectedPrompt(PromptMode.PRIVILEGED_EXEC, m.groupValues[1], tailLines)
        }
        CISCO_USER_REGEX.matchEntire(tailLines)?.let { m ->
            return DetectedPrompt(PromptMode.USER_EXEC, m.groupValues[1], tailLines)
        }
        return null
    }

    fun isCommandReadyPrompt(detected: DetectedPrompt?): Boolean {
        return detected?.let { isCommandReadyPrompt(it.mode) } ?: false
    }

    fun isCommandReadyPrompt(mode: PromptMode): Boolean {
        return mode in setOf(
            PromptMode.USER_EXEC,
            PromptMode.PRIVILEGED_EXEC,
            PromptMode.CONFIG
        )
    }

    /**
     * 检测串口回显中是否包含 CLI 报错信息，命中时返回具体报错行。
     */
    fun detectCliError(output: String): String? {
        val cleaned = AnsiStripper.clean(output)
        for (pattern in CLI_ERROR_PATTERNS) {
            val match = pattern.find(cleaned)
            if (match != null) {
                // Extract the full offending line
                val start = cleaned.lastIndexOf('\n', match.range.first).let { if (it < 0) 0 else it + 1 }
                val end = cleaned.indexOf('\n', match.range.last).let { if (it < 0) cleaned.length else it }
                return cleaned.substring(start, end).trim()
            }
        }
        return null
    }

    /**
     * 判断串口接收数据是否疑似波特率不匹配导致的大量乱码。
     */
    fun looksGarbled(bytes: ByteArray): Boolean {
        if (bytes.size < 6) return false
        var nonPrintable = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val ok = v == 9 || v == 10 || v == 13 || v == 27 || (v in 32..126)
            if (!ok) nonPrintable++
        }
        return nonPrintable.toDouble() / bytes.size > 0.45
    }
}
