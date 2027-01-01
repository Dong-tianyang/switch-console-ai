package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.PortSnapshot
import com.switchconsole.ai.serial.ConsoleOutput
import com.switchconsole.ai.ui.theme.NocColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SnapshotsScreen(
    snapshots: List<PortSnapshot>,
    onTriggerRollback: (PortSnapshot) -> Unit,
    onDeleteSnapshot: (String) -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NocColors.Background)
            .padding(14.dp)
    ) {
        Text(
            text = "端口配置快照与一键回滚",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = NocColors.TextPrimary
        )
        Text(
            text = "每次确认修改端口前自动留存原配置快照，也可语音说「撤销刚才的端口修改」触发回滚。",
            fontSize = 12.sp,
            color = NocColors.TextSecondary
        )
        Spacer(Modifier.height(12.dp))

        if (snapshots.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无端口修改快照", color = NocColors.TextMuted)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(snapshots, key = { it.id }) { snap ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = NocColors.Surface),
                        border = BorderStroke(1.dp, NocColors.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${snap.interfaceName}  ·  ${snap.vendor.displayName}",
                                        color = NocColors.Cyan,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                    Text(
                                        text = "${snap.deviceName} · ${timeFmt.format(Date(snap.timestampMs))}",
                                        color = NocColors.TextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                                IconButton(onClick = { onDeleteSnapshot(snap.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除", tint = NocColors.TextMuted, modifier = Modifier.size(18.dp))
                                }
                            }

                            Text("触发指令：${snap.userUtterance}", color = NocColors.TextSecondary, fontSize = 12.sp)

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NocColors.TerminalBg)
                                    .padding(8.dp)
                            ) {
                                Column {
                                    Text("修改前原配置：", color = NocColors.Emerald, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = ConsoleOutput.mask(snap.previousConfig),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = NocColors.TextSecondary
                                    )
                                }
                            }

                            snap.verifiedConfig?.let { after ->
                                val before = ConsoleOutput.interfaceConfiguration(snap.previousConfig, snap.interfaceName)
                                if (before != null) {
                                    val oldLines = before.lines().map(String::trim)
                                    val newLines = after.lines().map(String::trim)
                                    val diff = (oldLines - newLines.toSet()).map { "− $it" to NocColors.Crimson } +
                                        (newLines - oldLines.toSet()).map { "+ $it" to NocColors.Emerald }
                                    Text("变更对比", color = NocColors.TextPrimary, fontSize = 12.sp)
                                    if (diff.isEmpty()) Text("设备回读的配置行与快照一致", color = NocColors.TextSecondary, fontSize = 11.sp)
                                    diff.forEach { (line, color) ->
                                        Text(line, color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                    }
                                } else {
                                    Text("变更后回读", color = NocColors.TextPrimary, fontSize = 12.sp)
                                    Text(after, color = NocColors.TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = { onTriggerRollback(snap) },
                                    colors = ButtonDefaults.buttonColors(containerColor = NocColors.Amber, contentColor = Color.Black)
                                ) {
                                    Icon(Icons.Default.Restore, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("回滚此端口", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
