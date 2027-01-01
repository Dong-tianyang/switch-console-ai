package com.switchconsole.ai.serial

import com.switchconsole.ai.model.SwitchVendor

internal data class SurveyQuery(val label: String, val command: String)
internal data class PortStatus(val name: String, val physical: String, val protocol: String?) {
    val online get() = physical.equals("up", true) && (protocol == null || protocol.equals("up", true))
}
data class PortSurvey(
    val loading: Boolean = false,
    val device: String = "",
    val findings: Map<String, String> = emptyMap(),
    val error: String? = null
) {
    internal val ports get() = parsePortStatus(findings["端口状态"].orEmpty())
}

internal fun surveyCommands(vendor: SwitchVendor): List<SurveyQuery> {
    val ports = when (vendor) {
        SwitchVendor.CISCO, SwitchVendor.RUIJIE, SwitchVendor.GENERIC -> "show interfaces status"
        SwitchVendor.ZTE_V2, SwitchVendor.ZTE_V3 -> "show interface brief"
        else -> "display interface brief"
    }
    val queries = when (vendor) {
        SwitchVendor.HUAWEI, SwitchVendor.H3C -> listOf(
            SurveyQuery("CPU", "display cpu-usage"),
            SurveyQuery("内存", "display memory-usage"),
            SurveyQuery("温度", "display temperature"),
        )
        SwitchVendor.CISCO -> listOf(
            SurveyQuery("CPU", "show processes cpu"),
            SurveyQuery("内存", "show memory statistics"),
            SurveyQuery("环境", "show environment"),
        )
        else -> emptyList()
    }
    return listOf(SurveyQuery("端口状态", ports)) + queries
}

internal fun portDetailCommand(vendor: SwitchVendor, name: String): String =
    when (vendor) {
        SwitchVendor.HUAWEI, SwitchVendor.H3C, SwitchVendor.UNKNOWN -> "display interface $name"
        else -> "show interface $name"
    }

private val portName = Regex("[A-Za-z][A-Za-z0-9.-]*[0-9]+(?:[/.:][0-9]+)+")
private val briefStates = setOf("up", "down", "*down", "adm", "administratively", "disabled")
private val statusStates = setOf("connected", "notconnect", "disabled", "err-disabled", "inactive", "monitoring")

internal fun parsePortStatus(output: String): List<PortStatus> =
    output.lineSequence().mapNotNull { line ->
        val columns = line.trim().split(Regex("\\s+"))
        if (columns.size < 2 || !portName.matches(columns.first())) return@mapNotNull null
        val state = columns[1].lowercase()
        if (state in briefStates) {
            PortStatus(columns.first(), state, columns.getOrNull(2)?.takeIf { it.lowercase() in briefStates })
        } else {
            // Cisco may include a freeform port description before the Status column.
            val index = (1..columns.size - 4).firstOrNull {
                columns[it].lowercase() in statusStates &&
                    columns[it + 1].matches(Regex("[0-9]+|trunk|routed|unassigned"))
            } ?: return@mapNotNull null
            PortStatus(columns.first(), if (columns[index] == "connected") "up" else columns[index], null)
        }
    }.distinctBy { it.name }.toList()
