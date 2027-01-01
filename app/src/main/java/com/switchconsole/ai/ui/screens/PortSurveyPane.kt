package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.TerminalLineType
import com.switchconsole.ai.serial.PortSurvey
import com.switchconsole.ai.ui.theme.WorkbenchColors

@Composable
internal fun PortSurveyPane(
    survey: PortSurvey,
    canRead: Boolean,
    onSurvey: (Boolean) -> Unit,
    onDetail: (String) -> Unit,
    onShare: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton(onClick = { onSurvey(false) }, enabled = canRead && !survey.loading) { Text("读端口") }
        TextButton(onClick = { onSurvey(true) }, enabled = canRead && !survey.loading) { Text("巡检") }
        TextButton(onClick = onShare, enabled = !survey.loading && survey.findings.isNotEmpty()) { Text("导出") }
    }
    if (survey.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    val ports = survey.ports
    LazyColumn(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp)) {
        survey.error?.let { error -> item { Text(error, color = WorkbenchColors.Amber, fontSize = 12.sp) } }
        if (ports.isNotEmpty()) {
            item { Text("${ports.size} 个端口 · ${ports.count { it.online }} 在线", fontSize = 12.sp) }
            items(ports.chunked(3)) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    row.forEach { port ->
                        FilledTonalButton(
                            onClick = { onDetail(port.name) },
                            enabled = canRead && !survey.loading,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(3.dp)
                        ) {
                            Column {
                                Text(port.name.replace(Regex("^(GigabitEthernet|GE)", RegexOption.IGNORE_CASE), "GE"),
                                    fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1)
                                Text(port.physical.uppercase(), fontSize = 10.sp,
                                    color = if (port.online) WorkbenchColors.Emerald else WorkbenchColors.Amber)
                            }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else if (!survey.loading && survey.findings.isEmpty() && survey.error == null) {
            item { Text("连接并登录后，读取端口状态。", fontSize = 12.sp) }
        } else if (survey.findings.containsKey("端口状态")) {
            item { Text("此回显无法解析为端口列表，请查看终端。", fontSize = 12.sp) }
        }
        survey.findings.filterKeys { it != "端口状态" }.forEach { (label, output) ->
            item {
                HorizontalDivider()
                Text(label, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                Text(output, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun SessionRecords(lines: List<TerminalLine>, onOpenAudit: () -> Unit) {
    TextButton(onClick = onOpenAudit) { Text("打开完整审计") }
    val records = lines.filter { it.type in setOf(TerminalLineType.TX, TerminalLineType.WARNING, TerminalLineType.ERROR) }
        .takeLast(80).asReversed()
    LazyColumn(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp)) {
        items(records, key = { it.id }) { line ->
            Text(line.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 5.dp))
            HorizontalDivider()
        }
    }
}
