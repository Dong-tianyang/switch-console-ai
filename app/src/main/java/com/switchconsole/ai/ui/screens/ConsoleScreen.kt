package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.SerialConfig
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.TerminalLineType
import com.switchconsole.ai.ui.theme.NocColors

@Composable
fun ConsoleScreen(
    connectionState: ConnectionState,
    deviceContext: DeviceContext,
    terminalLines: List<TerminalLine>,
    isInitializing: Boolean,
    workflowPhase: AiWorkflowPhase,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onOpenConnectionDialog: () -> Unit,
    onQuickConnectUsb: () -> Unit,
    onDisconnect: () -> Unit,
    onSwitchBaudRate: (Int) -> Unit,
    onReInitDevice: () -> Unit,
    onSendManualCommand: (String) -> Unit,
    onSendEnter: () -> Unit,
    onSendCtrlC: () -> Unit,
    onSendQuestionMark: () -> Unit,
    onSendTab: () -> Unit,
    onClearTerminal: () -> Unit,
    onTriggerLatestRollback: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onSubmitAiText: (String) -> Unit
) {
    val listState = rememberLazyListState()
    var manualInput by remember { mutableStateOf("") }
    var showBaudMenu by remember { mutableStateOf(false) }
    var showAiTextPromptDialog by remember { mutableStateOf(false) }

    LaunchedEffect(terminalLines.size) {
        if (terminalLines.isNotEmpty()) {
            listState.animateScrollToItem(terminalLines.lastIndex)
        }
    }

    val isConnected = connectionState is ConnectionState.Connected
    val isListening = workflowPhase is AiWorkflowPhase.Listening

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NocColors.Background)
    ) {
        // 1. Top Status & Explicit Connect/Disconnect Header
        Surface(
            color = NocColors.Surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Device Info Summary
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(NocColors.SurfaceVariant)
                            .border(
                                1.dp,
                                when (connectionState) {
                                    is ConnectionState.Connected -> NocColors.Emerald
                                    is ConnectionState.Connecting -> NocColors.Amber
                                    is ConnectionState.Error -> NocColors.Crimson
                                    is ConnectionState.Disconnected -> NocColors.Border
                                },
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onOpenConnectionDialog() }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    when (connectionState) {
                                        is ConnectionState.Connected -> NocColors.Emerald
                                        is ConnectionState.Connecting -> NocColors.Amber
                                        is ConnectionState.Error -> NocColors.Crimson
                                        is ConnectionState.Disconnected -> NocColors.TextMuted
                                    }
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when (connectionState) {
                                    is ConnectionState.Connected -> connectionState.label
                                    is ConnectionState.Connecting -> "正在连接..."
                                    is ConnectionState.Error -> "连接失败"
                                    is ConnectionState.Disconnected -> "未连接交换机"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = NocColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when (connectionState) {
                                    is ConnectionState.Connected -> deviceContext.summaryLabel
                                    is ConnectionState.Connecting -> connectionState.label
                                    is ConnectionState.Error -> "点击右侧按钮重新连接"
                                    is ConnectionState.Disconnected -> "支持 FT232R 串口线 / 模拟交换机"
                                },
                                fontSize = 11.sp,
                                color = if (isConnected) NocColors.Cyan else NocColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Baud Rate Selector
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = NocColors.SurfaceVariant,
                            border = BorderStroke(1.dp, NocColors.Border),
                            modifier = Modifier.clickable { showBaudMenu = true }
                        ) {
                            Text(
                                text = "${deviceContext.detectedBaudRate}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = NocColors.Cyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showBaudMenu,
                            onDismissRequest = { showBaudMenu = false }
                        ) {
                            SerialConfig.COMMON_BAUD_RATES.forEach { baud ->
                                DropdownMenuItem(
                                    text = { Text("$baud 8N1") },
                                    onClick = {
                                        showBaudMenu = false
                                        onSwitchBaudRate(baud)
                                    }
                                )
                            }
                        }
                    }

                    // Explicit Primary Connect / Disconnect Button
                    if (isConnected) {
                        IconButton(onClick = onReInitDevice, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = "重新探测", tint = NocColors.Cyan, modifier = Modifier.size(18.dp))
                        }
                        Button(
                            onClick = onDisconnect,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = NocColors.Crimson,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("断开", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onOpenConnectionDialog,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = NocColors.Emerald,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text("连接交换机", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Explicit Persistent Connection Result Feedback Banner
                Spacer(Modifier.height(6.dp))
                ConnectionResultBanner(
                    connectionState = connectionState,
                    deviceContext = deviceContext,
                    isInitializing = isInitializing,
                    onRetryOrConnect = onOpenConnectionDialog
                )

                if (isInitializing) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = NocColors.Cyan
                    )
                }
            }
        }

        // 2. Live AI Workflow Progress Strip (Recon / Executing / Verifying / Error Fixing)
        WorkflowStatusBanner(workflowPhase = workflowPhase)

        // 3. Real-Time Monospace Terminal Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(NocColors.TerminalBg)
        ) {
            if (terminalLines.isEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "SwitchConsole AI 终端就绪",
                        color = NocColors.Cyan,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "请先连接交换机 Console 口（优先适配 FTDI FT232R 有线串口线，兼容 CH340 / CP2102），或直接接入内置模拟交换机体验全流程：",
                        color = NocColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Button(
                        onClick = onQuickConnectUsb,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = NocColors.Emerald,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Cable, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("一键连接有线 USB Console (FT232R)", fontWeight = FontWeight.Bold)
                    }
                    androidx.compose.material3.OutlinedButton(
                        onClick = onOpenConnectionDialog,
                        border = BorderStroke(1.dp, NocColors.Cyan),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("选择设备 / 接入模拟交换机 (中兴V3 · 华为 · 华三)", color = NocColors.Cyan)
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(terminalLines, key = { it.id }) { line ->
                        val color = when (line.type) {
                            TerminalLineType.RX -> Color(0xFFD1FAE5)
                            TerminalLineType.TX -> NocColors.Cyan
                            TerminalLineType.AI -> NocColors.Purple
                            TerminalLineType.SYSTEM -> NocColors.TextMuted
                            TerminalLineType.WARNING -> NocColors.Amber
                            TerminalLineType.ERROR -> NocColors.Crimson
                        }
                        Text(
                            text = line.text,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = color
                        )
                    }
                }
            }
        }

        // 4. Quick Hardware / Terminal Keys Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NocColors.Surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QuickKeyButton("Enter", onClick = onSendEnter)
            QuickKeyButton("Ctrl+C", accent = NocColors.Crimson, onClick = onSendCtrlC)
            QuickKeyButton("?", onClick = onSendQuestionMark)
            QuickKeyButton("Tab", onClick = onSendTab)
            QuickKeyButton("回滚上次", accent = NocColors.Amber, onClick = onTriggerLatestRollback)
            QuickKeyButton("清屏", onClick = onClearTerminal)
        }

        // 5. Manual CLI Input Bar (Always available for offline / login / manual takeover)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(NocColors.Surface)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            OutlinedTextField(
                value = manualInput,
                onValueChange = { manualInput = it },
                placeholder = {
                    Text(
                        "手动输入 CLI 命令（无网/登录时随时接管）",
                        fontSize = 12.sp,
                        color = NocColors.TextMuted
                    )
                },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = NocColors.TextPrimary
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        onSendManualCommand(manualInput)
                        manualInput = ""
                    }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = NocColors.TerminalBg,
                    unfocusedContainerColor = NocColors.TerminalBg,
                    focusedBorderColor = NocColors.Cyan,
                    unfocusedBorderColor = NocColors.Border
                ),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = {
                    onSendManualCommand(manualInput)
                    manualInput = ""
                },
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(NocColors.SurfaceVariant)
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送 CLI", tint = NocColors.Cyan)
            }
        }

        // 6. Bottom AI Voice Push-To-Talk Dock
        Surface(
            color = NocColors.Surface,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                // Push-to-Talk Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isListening) NocColors.Crimson
                            else NocColors.CyanDim
                        )
                        .pointerInput(hasAudioPermission, isConnected) {
                            detectTapGestures(
                                onPress = {
                                    if (!hasAudioPermission) {
                                        onRequestAudioPermission()
                                        return@detectTapGestures
                                    }
                                    onStartVoice()
                                    tryAwaitRelease()
                                    onStopVoice()
                                }
                            )
                        }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.KeyboardVoice,
                            contentDescription = "按住说话",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isListening) "松开结束 · 正在聆听..." else "按住说话 · AI 语音配置交换机",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }

                // Natural language text shortcut (for noisy server rooms & quick acceptance tests)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NocColors.SurfaceVariant,
                    border = BorderStroke(1.dp, NocColors.Purple.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .height(48.dp)
                        .clickable { showAiTextPromptDialog = true }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "文字指令", tint = NocColors.Purple, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("AI文字", color = NocColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (showAiTextPromptDialog) {
        AiNaturalLanguageDialog(
            onSubmit = { text ->
                showAiTextPromptDialog = false
                onSubmitAiText(text)
            },
            onDismiss = { showAiTextPromptDialog = false }
        )
    }
}

@Composable
private fun WorkflowStatusBanner(workflowPhase: AiWorkflowPhase) {
    when (workflowPhase) {
        is AiWorkflowPhase.Listening -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Crimson.copy(alpha = 0.2f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.KeyboardVoice, null, tint = NocColors.Crimson, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = workflowPhase.partialText.ifBlank { "正在聆听中文语音指令..." },
                    color = NocColors.TextPrimary,
                    fontSize = 13.sp
                )
            }
        }

        is AiWorkflowPhase.ReconRunning -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Purple.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = NocColors.Purple
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workflowPhase.statusText,
                        color = NocColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (workflowPhase.steps.isNotEmpty()) {
                        Text(
                            text = "已完成 ${workflowPhase.steps.size} 步只读侦察",
                            color = NocColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        is AiWorkflowPhase.Executing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Emerald.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = NocColors.Emerald
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "正在执行 (${workflowPhase.currentIndex}/${workflowPhase.total}): ${workflowPhase.currentCommand}",
                    color = NocColors.Emerald,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        }

        is AiWorkflowPhase.Verifying -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Cyan.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = NocColors.Cyan)
                Spacer(Modifier.width(10.dp))
                Text("正在自动核验 ${workflowPhase.targetInterface} 最新配置与物理状态...", color = NocColors.Cyan, fontSize = 12.sp)
            }
        }

        is AiWorkflowPhase.ErrorFixing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Amber.copy(alpha = 0.2f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = NocColors.Amber)
                Spacer(Modifier.width(10.dp))
                Text("报错已中止，AI 正在分析修正方案...", color = NocColors.Amber, fontSize = 12.sp)
            }
        }

        else -> Unit
    }
}

@Composable
private fun ConnectionResultBanner(
    connectionState: ConnectionState,
    deviceContext: DeviceContext,
    isInitializing: Boolean,
    onRetryOrConnect: () -> Unit
) {
    when (connectionState) {
        is ConnectionState.Connected -> {
            val statusText = if (isInitializing) {
                "✅ 串口已连接 (${connectionState.baudRate} 8N1)，正在自动识别交换机型号..."
            } else {
                "✅ 连接成功 · ${deviceContext.summaryLabel} (${connectionState.baudRate} 8N1)"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NocColors.Emerald.copy(alpha = 0.14f))
                    .border(1.dp, NocColors.Emerald.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = statusText,
                    color = NocColors.Emerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        is ConnectionState.Connecting -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NocColors.Amber.copy(alpha = 0.14f))
                    .border(1.dp, NocColors.Amber.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = NocColors.Amber
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "⏳ ${connectionState.label}",
                    color = NocColors.Amber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        is ConnectionState.Error -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NocColors.Crimson.copy(alpha = 0.16f))
                    .border(1.dp, NocColors.Crimson, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "❌ 连接失败：${connectionState.message}",
                    color = NocColors.Crimson,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = onRetryOrConnect,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text("重试", color = NocColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        is ConnectionState.Disconnected -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NocColors.SurfaceVariant)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "⚪ 当前未连接交换机，点击右上角「连接交换机」开始接入",
                    color = NocColors.TextSecondary,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun QuickKeyButton(
    label: String,
    accent: Color = NocColors.TextSecondary,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = NocColors.SurfaceVariant,
        border = BorderStroke(1.dp, NocColors.Border),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun AiNaturalLanguageDialog(
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    val samples = listOf(
        "将 1/0/1 端口改成 access，vlan 20",
        "查一下 1/0/1 的状态和接的什么设备",
        "把 24 口改成 access vlan 20",
        "撤销刚才的端口修改",
        "重启交换机"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NocColors.Surface,
        title = { Text("输入自然语言 AI 指令", color = NocColors.TextPrimary, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("适用于嘈杂机房不便语音或快速验收测试：", fontSize = 12.sp, color = NocColors.TextSecondary)
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("例如：将 1/0/1 端口改成 access，vlan 20", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("常用验收用例快捷填入：", fontSize = 11.sp, color = NocColors.TextMuted)
                samples.forEach { s ->
                    AssistChip(
                        onClick = { input = s },
                        label = { Text(s, fontSize = 11.sp) }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (input.isNotBlank()) onSubmit(input) },
                enabled = input.isNotBlank()
            ) {
                Text("发送给 AI")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
