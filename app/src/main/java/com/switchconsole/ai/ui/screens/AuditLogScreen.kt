package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.AuditCategory
import com.switchconsole.ai.model.AuditEntry
import com.switchconsole.ai.ui.theme.NocColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AuditLogScreen(
    entries: List<AuditEntry>,
    onExportLogs: (String?) -> Unit,
    onClearLogs: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }
    val dates = remember(entries) { entries.map { it.dateKey }.distinct().sortedDescending() }
    var selectedDate by remember { mutableStateOf<String?>(null) }
    var expandedId by remember { mutableStateOf<String?>(null) }

    val filtered = remember(entries, selectedDate) {
        if (selectedDate == null) entries else entries.filter { it.dateKey == selectedDate }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NocColors.Background)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "本地运维审计日志",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = NocColors.TextPrimary
                )
                Text(
                    text = "按日期记录串口交互、语音原文、AI 提案及回显，便于事后追溯。",
                    fontSize = 12.sp,
                    color = NocColors.TextSecondary
                )
            }
            IconButton(onClick = { onExportLogs(selectedDate) }) {
                Icon(Icons.Default.Share, contentDescription = "导出日志", tint = NocColors.Cyan)
            }
            IconButton(onClick = onClearLogs) {
                Icon(Icons.Default.DeleteSweep, contentDescription = "清空", tint = NocColors.TextMuted)
            }
        }

        if (dates.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedDate == null,
                    onClick = { selectedDate = null },
                    label = { Text("全部 (${entries.size})", fontSize = 11.sp) }
                )
                dates.forEach { d ->
                    FilterChip(
                        selected = selectedDate == d,
                        onClick = { selectedDate = d },
                        label = { Text(d, fontSize = 11.sp) }
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无审计记录", color = NocColors.TextMuted)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(filtered, key = { it.id }) { entry ->
                    val badgeColor = when (entry.category) {
                        AuditCategory.SAFETY_BLOCK -> NocColors.Crimson
                        AuditCategory.EXECUTION, AuditCategory.ROLLBACK -> NocColors.Emerald
                        AuditCategory.AI_PROPOSAL -> NocColors.Amber
                        AuditCategory.VOICE_INPUT, AuditCategory.AI_RECON -> NocColors.Purple
                        else -> NocColors.Cyan
                    }
                    val expanded = expandedId == entry.id

                    Card(
                        colors = CardDefaults.cardColors(containerColor = NocColors.Surface),
                        border = BorderStroke(1.dp, NocColors.Border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedId = if (expanded) null else entry.id }
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = badgeColor.copy(alpha = 0.18f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = entry.category.label,
                                        color = badgeColor,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${entry.vendor} · ${entry.deviceName}",
                                    color = NocColors.TextSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = timeFmt.format(Date(entry.timestampMs)),
                                    color = NocColors.TextMuted,
                                    fontSize = 10.sp
                                )
                            }
                            Text(
                                text = entry.summary,
                                color = NocColors.TextPrimary,
                                fontSize = 13.sp
                            )
                            if (expanded && entry.detail.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(NocColors.TerminalBg)
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = entry.detail,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = NocColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
