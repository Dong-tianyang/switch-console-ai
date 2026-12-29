package com.switchconsole.ai.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.switchconsole.ai.model.BluetoothDeviceSummary
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ExecutionResult
import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.model.MockSwitchProfile
import com.switchconsole.ai.model.ReconTraceStep
import com.switchconsole.ai.model.SerialConfig
import com.switchconsole.ai.model.UsbDeviceSummary
import com.switchconsole.ai.ui.theme.NocColors

/**
 * 强制安全防呆弹窗：变更确认卡片。
 * 清晰展示设备型号、目标端口当前配置、LLDP 上联风险告警、可编辑的逐行 CLI 命令，以及【确认执行】/【取消】按钮。
 */
@Composable
fun ChangeConfirmationDialog(
    proposal: ChangeProposal,
    reconSteps: List<ReconTraceStep>,
    onConfirm: (List<String>) -> Unit,
    onCancel: () -> Unit
) {
    var editableCommandsText by remember(proposal.id) {
        mutableStateOf(proposal.commands.joinToString("\n"))
    }
    var showReconTrace by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(16.dp),
            color = NocColors.Surface,
            border = BorderStroke(
                1.5.dp,
                when (proposal.lldpAnalysis.level) {
                    LldpRiskLevel.CRITICAL -> NocColors.Crimson
                    LldpRiskLevel.CAUTION -> NocColors.Amber
                    LldpRiskLevel.NONE -> NocColors.Cyan
                }
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (proposal.lldpAnalysis.level == LldpRiskLevel.CRITICAL) Icons.Default.Warning else Icons.Default.Security,
                        contentDescription = null,
                        tint = if (proposal.lldpAnalysis.level == LldpRiskLevel.CRITICAL) NocColors.Crimson else NocColors.Cyan,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                proposal.isRollback -> "端口配置回滚确认"
                                proposal.isCorrection -> "AI 报错自纠 · 修正方案确认"
                                else -> "生产网配置变更确认"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = NocColors.TextPrimary
                        )
                        Text(
                            text = proposal.deviceSummary,
                            fontSize = 12.sp,
                            color = NocColors.Cyan
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Auto-correction error notice
                    if (proposal.isCorrection && !proposal.previousError.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(NocColors.Amber.copy(alpha = 0.14f))
                                .border(1.dp, NocColors.Amber, RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "上次报错已中止：${proposal.previousError}\nAI 已分析原因并重新生成修正命令：",
                                color = NocColors.Amber,
                                fontSize = 12.sp
                            )
                        }
                    }

                    // LLDP / CDP Uplink Risk Banner
                    if (proposal.lldpAnalysis.level != LldpRiskLevel.NONE) {
                        val isCritical = proposal.lldpAnalysis.level == LldpRiskLevel.CRITICAL
                        val alertColor = if (isCritical) NocColors.Crimson else NocColors.Amber
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(alertColor.copy(alpha = 0.16f))
                                .border(1.5.dp, alertColor, RoundedCornerShape(10.dp))
                                .padding(12.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = alertColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = proposal.lldpAnalysis.level.label,
                                        color = alertColor,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                }
                                Text(
                                    text = proposal.lldpAnalysis.summary,
                                    color = NocColors.TextPrimary,
                                    fontSize = 12.sp
                                )
                                if (proposal.lldpAnalysis.detectedDevices.isNotEmpty()) {
                                    Text(
                                        text = proposal.lldpAnalysis.detectedDevices.joinToString("\n"),
                                        color = alertColor,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }

                    // Target interface & current config
                    Card(
                        colors = CardDefaults.cardColors(containerColor = NocColors.TerminalBg),
                        border = BorderStroke(1.dp, NocColors.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "目标接口：${proposal.targetInterface}",
                                color = NocColors.Emerald,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = proposal.currentPortConfig,
                                color = NocColors.TextSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    // Rationale
                    if (proposal.rationale.isNotBlank()) {
                        Text(
                            text = "侦察说明：${proposal.rationale}",
                            color = NocColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }

                    // Editable CLI Commands
                    Text(
                        text = "即将逐行下发的 CLI 命令（可点击手动微调）：",
                        color = NocColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = editableCommandsText,
                        onValueChange = { editableCommandsText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 210.dp),
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            color = NocColors.Cyan,
                            lineHeight = 19.sp
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = NocColors.TerminalBg,
                            unfocusedContainerColor = NocColors.TerminalBg,
                            focusedBorderColor = NocColors.Cyan,
                            unfocusedBorderColor = NocColors.Border
                        )
                    )

                    // Optional Recon Trace
                    if (reconSteps.isNotEmpty()) {
                        TextButton(onClick = { showReconTrace = !showReconTrace }) {
                            Text(
                                text = if (showReconTrace) "收起前置侦察记录 (${reconSteps.size})" else "查看前置只读侦察记录 (${reconSteps.size})",
                                fontSize = 12.sp
                            )
                        }
                        if (showReconTrace) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NocColors.TerminalBg)
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                reconSteps.forEach { step ->
                                    Text(
                                        text = "$ ${step.command}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = if (step.isError) NocColors.Crimson else NocColors.Emerald
                                    )
                                    Text(
                                        text = step.outputPreview,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = NocColors.TextMuted
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = NocColors.Border)
                Spacer(Modifier.height(10.dp))

                // Action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, NocColors.Border)
                    ) {
                        Text("取消", color = NocColors.TextPrimary)
                    }
                    Button(
                        onClick = {
                            val lines = editableCommandsText.lines()
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                            onConfirm(lines)
                        },
                        modifier = Modifier.weight(1.3f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (proposal.lldpAnalysis.level == LldpRiskLevel.CRITICAL) NocColors.Crimson else NocColors.Emerald,
                            contentColor = Color.White
                        )
                    ) {
                        Text(
                            text = if (proposal.lldpAnalysis.level == LldpRiskLevel.CRITICAL) "已知晓风险，确认执行" else "确认执行",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ExecutionCompletedDialog(
    result: ExecutionResult,
    saveCommand: String,
    onSaveConfig: () -> Unit,
    onSkipSave: () -> Unit,
    onSpeak: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onSkipSave,
        containerColor = NocColors.Surface,
        icon = {
            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = NocColors.Emerald, modifier = Modifier.size(32.dp))
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("执行完成并已核验", color = NocColors.TextPrimary, modifier = Modifier.weight(1f))
                IconButton(onClick = { onSpeak(result.spokenSummary) }) {
                    Icon(Icons.Default.VolumeUp, contentDescription = "播报", tint = NocColors.Cyan)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(result.summary, color = NocColors.TextPrimary, fontSize = 14.sp)
                if (result.snapshotId != null) {
                    Text(
                        text = "✅ 修改前端口快照已保存在本地，可随时在「快照」页或语音说“撤销刚才的修改”一键回滚。",
                        color = NocColors.Emerald,
                        fontSize = 12.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(NocColors.TerminalBg)
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = result.verificationOutput.ifBlank { "（无核验回显）" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = NocColors.TextSecondary
                    )
                }
                Text(
                    text = "是否立即执行保存配置（$saveCommand）？",
                    color = NocColors.Amber,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onSaveConfig,
                colors = ButtonDefaults.buttonColors(containerColor = NocColors.Emerald)
            ) {
                Text("保存配置 ($saveCommand)", color = Color.White)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onSkipSave) {
                Text("暂不保存", color = NocColors.TextSecondary)
            }
        }
    )
}

@Composable
fun ReadonlyResultDialog(
    utterance: String,
    summary: String,
    spokenSummary: String,
    details: String,
    reconSteps: List<ReconTraceStep>,
    onSpeak: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NocColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("只读查询结果", color = NocColors.Cyan, modifier = Modifier.weight(1f))
                IconButton(onClick = { onSpeak(spokenSummary) }) {
                    Icon(Icons.Default.VolumeUp, contentDescription = "语音播报", tint = NocColors.Cyan)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("指令：$utterance", fontSize = 12.sp, color = NocColors.TextMuted)
                Text(summary, fontSize = 14.sp, color = NocColors.TextPrimary)
                if (details.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(NocColors.TerminalBg)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = details,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = NocColors.TextSecondary
                        )
                    }
                }
                if (reconSteps.isNotEmpty()) {
                    Text(
                        text = "已执行只读命令：${reconSteps.joinToString(" ; ") { it.command }}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = NocColors.TextMuted
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("知道了") }
        }
    )
}

@Composable
fun SafetyBlockedDialog(
    title: String,
    reason: String,
    blockedCommands: List<String>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NocColors.Surface,
        icon = {
            Icon(Icons.Default.Warning, contentDescription = null, tint = NocColors.Crimson, modifier = Modifier.size(34.dp))
        },
        title = {
            Text(title, color = NocColors.Crimson, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(reason, color = NocColors.TextPrimary, fontSize = 14.sp)
                if (blockedCommands.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(NocColors.Crimson.copy(alpha = 0.14f))
                            .border(1.dp, NocColors.Crimson, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = blockedCommands.joinToString("\n"),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = NocColors.Crimson
                        )
                    }
                }
                Text(
                    text = "如需执行高危运维操作，请通过下方手动串口终端人工输入。",
                    color = NocColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = NocColors.Crimson)
            ) {
                Text("确认", color = Color.White)
            }
        }
    )
}

/**
 * 连接管理弹窗：支持 USB Console 线、6品牌模拟交换机、蓝牙串口 (SPP) 三种接入方式。
 */
@Composable
fun ConnectionDialog(
    usbDevices: List<UsbDeviceSummary>,
    btDevices: List<BluetoothDeviceSummary>,
    defaultBaudRate: Int,
    onRefresh: () -> Unit,
    onConnectUsb: (Int?, Int) -> Unit,
    onConnectMock: (MockSwitchProfile) -> Unit,
    onConnectBluetooth: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedBaud by remember { mutableIntStateOf(defaultBaudRate) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 600.dp),
            shape = RoundedCornerShape(16.dp),
            color = NocColors.Surface,
            border = BorderStroke(1.dp, NocColors.Border)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "连接交换机 Console 口",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = NocColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = NocColors.Cyan)
                    }
                }

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = NocColors.Surface,
                    contentColor = NocColors.Cyan
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("USB Console", fontSize = 12.sp) },
                        icon = { Icon(Icons.Default.Usb, null, modifier = Modifier.size(16.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("模拟交换机", fontSize = 12.sp) },
                        icon = { Icon(Icons.Default.Memory, null, modifier = Modifier.size(16.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("蓝牙 SPP", fontSize = 12.sp) },
                        icon = { Icon(Icons.Default.Bluetooth, null, modifier = Modifier.size(16.dp)) }
                    )
                }

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (selectedTab) {
                        0 -> {
                            Text("波特率 (8N1)：", fontSize = 12.sp, color = NocColors.TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(9600, 115200, 38400, 19200).forEach { baud ->
                                    FilterChip(
                                        selected = selectedBaud == baud,
                                        onClick = { selectedBaud = baud },
                                        label = { Text("$baud", fontSize = 11.sp) }
                                    )
                                }
                            }
                            Text(
                                text = "免 Root 支持：FTDI (FT232RL)、CH340/CH341、CP2102、PL2303、CDC",
                                fontSize = 11.sp,
                                color = NocColors.TextMuted
                            )
                            if (usbDevices.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(NocColors.TerminalBg)
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = "未检测到 USB 转串口线。\n请插入 Type-C 转 RJ45 Console 线并确认手机已开启 OTG 功能，然后点击右上角刷新；无硬件时可切换至「模拟交换机」体验全流程。",
                                        fontSize = 12.sp,
                                        color = NocColors.TextSecondary
                                    )
                                }
                            } else {
                                usbDevices.forEach { dev ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = NocColors.SurfaceVariant),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onConnectUsb(dev.deviceId, selectedBaud)
                                                onDismiss()
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.Usb, null, tint = NocColors.Cyan)
                                            Spacer(Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(dev.chipFamily, color = NocColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${dev.productName} · VID:0x${dev.vendorId.toString(16)} PID:0x${dev.productId.toString(16)}",
                                                    fontSize = 11.sp,
                                                    color = NocColors.TextSecondary
                                                )
                                            }
                                            Text("连接", color = NocColors.Emerald, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            Text(
                                text = "内置多品牌仿真交换机（无需物理 Console 线即可测试指纹探测、分页处理、Trunk 转 Access 报错自纠、LLDP 告警与回滚）：",
                                fontSize = 12.sp,
                                color = NocColors.TextSecondary
                            )
                            MockSwitchProfile.entries.forEach { profile ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = NocColors.SurfaceVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onConnectMock(profile)
                                            onDismiss()
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Build, null, tint = NocColors.Emerald, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(profile.displayName, color = NocColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                            Text(profile.description, color = NocColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Text("接入", color = NocColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        2 -> {
                            Text(
                                text = "已配对的蓝牙串口适配器（SPP / RFCOMM）：",
                                fontSize = 12.sp,
                                color = NocColors.TextSecondary
                            )
                            if (btDevices.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(NocColors.TerminalBg)
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = "未获取到已配对蓝牙设备（请先在系统蓝牙中配对蓝牙 Console 适配器并授予蓝牙权限）。",
                                        fontSize = 12.sp,
                                        color = NocColors.TextSecondary
                                    )
                                }
                            } else {
                                btDevices.forEach { dev ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = NocColors.SurfaceVariant),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onConnectBluetooth(dev.address)
                                                onDismiss()
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.Bluetooth, null, tint = NocColors.Cyan)
                                            Spacer(Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(dev.name, color = NocColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                                Text(dev.address, fontSize = 11.sp, color = NocColors.TextSecondary)
                                            }
                                            Text("连接", color = NocColors.Emerald, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}
