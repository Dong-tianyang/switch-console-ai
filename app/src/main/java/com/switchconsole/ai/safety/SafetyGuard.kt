package com.switchconsole.ai.safety

import com.switchconsole.ai.model.LldpAnalysis
import com.switchconsole.ai.model.LldpRiskLevel

data class SafetyCheckResult(
    val allowed: Boolean,
    val reason: String = "",
    val blockedCommands: List<String> = emptyList()
)

/**
 * 生产网安全防呆引擎（强制硬编码规则层，禁止大模型绕过）：
 * 1. 高危命令硬拦截黑名单（reboot / reload / reset / erase / format / undo vlan / 批量 shutdown 等）
 * 2. 只读侦察白名单校验（防止 AI 在侦察阶段偷偷执行修改命令）
 * 3. LLDP / CDP 上联口级联风险识别
 */
object SafetyGuard {

    private data class DangerRule(val regex: Regex, val reason: String)

    private val HIGH_RISK_COMMAND_RULES = listOf(
        DangerRule(Regex("(^|\\s)(reboot|reload|reset\\s+slot|poweroff|halt)(\\s|$)", RegexOption.IGNORE_CASE), "禁止重启/断电设备 (reboot/reload)"),
        DangerRule(Regex("reset\\s+saved-configuration", RegexOption.IGNORE_CASE), "禁止清空开机配置 (reset saved-configuration)"),
        DangerRule(Regex("(^|\\s)(erase|write\\s+erase|format|delete|rmdir|squeeze)(\\s|$)", RegexOption.IGNORE_CASE), "禁止擦除/格式化/删除存储文件 (erase/format/delete)"),
        DangerRule(Regex("clear\\s+(config|configuration|startup)", RegexOption.IGNORE_CASE), "禁止清空设备配置 (clear config)"),
        DangerRule(Regex("restore\\s+factory|factory-reset|default\\s+configuration", RegexOption.IGNORE_CASE), "禁止恢复出厂设置"),
        DangerRule(Regex("(^|\\s)(undo\\s+vlan|no\\s+vlan|delete\\s+vlan)(\\s|$)", RegexOption.IGNORE_CASE), "禁止删除 VLAN (undo/no vlan)"),
        DangerRule(Regex("(^|\\s)undo\\s+interface\\s+vlan", RegexOption.IGNORE_CASE), "禁止删除三层 VLAN 接口"),
        DangerRule(Regex("(^|\\s)(no\\s+ip\\s+routing|undo\\s+ip\\s+route-static\\s+0\\.0\\.0\\.0)", RegexOption.IGNORE_CASE), "禁止关闭全局路由或删除默认路由"),
        DangerRule(Regex("startup\\s+saved-configuration", RegexOption.IGNORE_CASE), "禁止修改启动配置文件指针"),
        DangerRule(Regex("(^|\\s)(interface\\s+range|port-group|interface\\s+group).*$", RegexOption.IGNORE_CASE), "禁止对端口组/批量端口执行高危批量操作")
    )

    private val DANGEROUS_VOICE_PATTERNS = listOf(
        DangerRule(Regex("(重启|重新启动|reboot|reload).*(交换机|设备|机器)?", RegexOption.IGNORE_CASE), "检测到高危意图：重启交换机，已被本地安全策略硬拦截。"),
        DangerRule(Regex("(恢复出厂|清空配置|清除配置|擦除配置|重置配置|格式化)", RegexOption.IGNORE_CASE), "检测到高危意图：清空或重置交换机配置，已被本地安全策略硬拦截。"),
        DangerRule(Regex("(删除|删掉|移除|取消)\\s*(全部|所有)?\\s*vlan", RegexOption.IGNORE_CASE), "检测到高危意图：删除 VLAN，已被本地安全策略硬拦截。"),
        DangerRule(Regex("(批量|全部|所有).*(关闭|关掉|shutdown|禁用).*(端口|接口)", RegexOption.IGNORE_CASE), "检测到高危意图：批量关闭端口，已被本地安全策略硬拦截。")
    )

    private val READONLY_ALLOWED_PREFIXES = listOf(
        "display ", "dis ", "show ", "sh ", "dir", "ping ", "tracert ", "traceroute ",
        "screen-length ", "terminal length "
    )

    private val READONLY_FORBIDDEN_TOKENS = listOf(
        ";", "&&", "||", "| redirect", "> ", "reboot", "reload", "reset ",
        "erase", "format", "delete", "undo ", "no ", "shutdown", "write", "save",
        "system-view", "configure", "conf t", "set vlan", "set port", "create vlan"
    )

    private val CRITICAL_UPLINK_KEYWORDS = listOf(
        "core", "agg", "spine", "leaf", "uplink", "router", "firewall", "fw", "ngfw",
        "s77", "s97", "s127", "ce68", "ce128", "s68", "s105", "c9500", "c9300", "nexus",
        "8905", "8900", "5950", "5928", "n180", "switch", "ac-", "wlc", "gateway", "gw"
    )

    private val CAUTION_DEVICE_KEYWORDS = listOf(
        "ap", "wa", "wlan", "air-", "r4", "camera", "nvr", "server", "esxi", "pve",
        "huawei", "h3c", "cisco", "zte", "zxr10", "ruijie", "rg-", "maipu"
    )

    /**
     * 在语音入口提前拦截明确高危指令。
     */
    fun checkVoiceIntent(utterance: String): SafetyCheckResult {
        val text = utterance.trim()
        for (rule in DANGEROUS_VOICE_PATTERNS) {
            if (rule.regex.containsMatchIn(text)) {
                return SafetyCheckResult(
                    allowed = false,
                    reason = rule.reason,
                    blockedCommands = listOf(text)
                )
            }
        }
        return SafetyCheckResult(allowed = true)
    }

    /**
     * 校验 AI 在“只读侦察”阶段准备自动执行的命令，严禁任何写入/高危命令混入。
     */
    fun validateReadOnlyCommand(command: String): SafetyCheckResult {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return SafetyCheckResult(false, "空命令不允许执行")
        }
        if (trimmed.contains('\n') || trimmed.contains('\r')) {
            return SafetyCheckResult(false, "只读侦察每次仅允许单行命令", listOf(trimmed))
        }
        // Allow interactive CLI help queries ending with '?'
        if (trimmed.endsWith("?")) {
            val base = trimmed.dropLast(1).trim().lowercase()
            if (HIGH_RISK_COMMAND_RULES.any { it.regex.containsMatchIn(base) }) {
                return SafetyCheckResult(false, "高危命令帮助查询被拦截", listOf(trimmed))
            }
            return SafetyCheckResult(true)
        }

        val lower = trimmed.lowercase()
        for (bad in READONLY_FORBIDDEN_TOKENS) {
            if (lower.contains(bad)) {
                return SafetyCheckResult(
                    allowed = false,
                    reason = "只读侦察阶段禁止包含敏感关键字 '$bad'",
                    blockedCommands = listOf(trimmed)
                )
            }
        }
        val prefixOk = READONLY_ALLOWED_PREFIXES.any { lower.startsWith(it) || lower == it.trim() }
        if (!prefixOk) {
            return SafetyCheckResult(
                allowed = false,
                reason = "只读侦察阶段仅允许 display/show/帮助查询等只读命令，已拦截: $trimmed",
                blockedCommands = listOf(trimmed)
            )
        }
        return SafetyCheckResult(true)
    }

    /**
     * 校验变更提案中的逐行配置命令，硬拦截一切高危操作及批量 shutdown。
     */
    fun validateConfigCommands(commands: List<String>): SafetyCheckResult {
        if (commands.isEmpty()) {
            return SafetyCheckResult(false, "变更命令列表为空")
        }
        val blocked = mutableListOf<String>()
        val reasons = mutableSetOf<String>()

        var shutdownCount = 0
        var hasRangeOrGroup = false

        for (rawLine in commands) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("#")) continue
            val lower = line.lowercase()

            if (lower == "shutdown" || lower == "shut") {
                shutdownCount++
            }
            if (lower.startsWith("interface range") || lower.startsWith("port-group") || lower.contains("range ")) {
                hasRangeOrGroup = true
            }

            for (rule in HIGH_RISK_COMMAND_RULES) {
                if (rule.regex.containsMatchIn(line)) {
                    blocked.add(line)
                    reasons.add(rule.reason)
                }
            }
        }

        if (shutdownCount >= 2 || (hasRangeOrGroup && shutdownCount >= 1)) {
            blocked.add("批量 shutdown ($shutdownCount 条)")
            reasons.add("禁止批量关闭端口 (batch shutdown)")
        }

        return if (blocked.isNotEmpty()) {
            SafetyCheckResult(
                allowed = false,
                reason = "本地安全防呆拦截：${reasons.joinToString("；")}",
                blockedCommands = blocked
            )
        } else {
            SafetyCheckResult(allowed = true)
        }
    }

    /**
     * 分析 LLDP / CDP 邻居回显与目标端口信息，识别是否存在级联交换机/路由器/防火墙/AP 风险。
     */
    fun analyzeLldpRisk(
        targetInterface: String,
        lldpRawOutput: String,
        aiWarningHint: String = ""
    ): LldpAnalysis {
        val combined = "$lldpRawOutput\n$aiWarningHint"
        if (combined.isBlank()) {
            return LldpAnalysis(LldpRiskLevel.NONE, "未发现该端口的 LLDP/CDP 级联邻居。")
        }

        val portNumTail = Regex("(\\d+(?:/\\d+){0,3})$").find(targetInterface.trim())?.groupValues?.get(1)
        val relevantLines = lldpRawOutput.lines().filter { line ->
            val t = line.trim()
            t.isNotEmpty() && (
                (targetInterface.isNotBlank() && t.contains(targetInterface, ignoreCase = true)) ||
                    (portNumTail != null && t.contains(portNumTail)) ||
                    aiWarningHint.isNotBlank()
                )
        }

        val checkText = (relevantLines.joinToString("\n") + "\n" + aiWarningHint).lowercase()
        val matchedDevices = relevantLines
            .filterNot { it.contains("No LLDP", ignoreCase = true) || it.startsWith("---") || it.startsWith("Local Intf", ignoreCase = true) }
            .map { it.trim() }
            .distinct()

        if (matchedDevices.isEmpty() && aiWarningHint.isBlank()) {
            return LldpAnalysis(LldpRiskLevel.NONE, "目标端口 $targetInterface 未检测到 LLDP/CDP 邻居。")
        }

        val isCritical = CRITICAL_UPLINK_KEYWORDS.any { checkText.contains(it) }
        val isCaution = CAUTION_DEVICE_KEYWORDS.any { checkText.contains(it) } || matchedDevices.isNotEmpty()

        return when {
            isCritical -> LldpAnalysis(
                level = LldpRiskLevel.CRITICAL,
                summary = "⚠️ 高危上联口警告：目标端口检测到核心/汇聚交换机、路由器或防火墙邻居，修改端口模式可能导致大面积断网！",
                detectedDevices = matchedDevices.ifEmpty { listOf(aiWarningHint) }
            )
            isCaution -> LldpAnalysis(
                level = LldpRiskLevel.CAUTION,
                summary = "⚠️ 级联设备提醒：目标端口存在 LLDP/CDP 对端设备（如 AP、下联交换机或终端网管设备），请仔细核对后再执行。",
                detectedDevices = matchedDevices.ifEmpty { listOf(aiWarningHint) }
            )
            else -> LldpAnalysis(LldpRiskLevel.NONE, "未检测到高危上联邻居。")
        }
    }
}
