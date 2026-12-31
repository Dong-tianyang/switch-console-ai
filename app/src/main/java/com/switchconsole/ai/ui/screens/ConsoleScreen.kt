package com.switchconsole.ai.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ChatMessage
import com.switchconsole.ai.model.ChatRole
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.model.ProposalCardStatus
import com.switchconsole.ai.model.SerialConfig
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.TerminalLineType
import com.switchconsole.ai.model.VoiceRecordingState
import com.switchconsole.ai.ui.theme.NocColors
import kotlin.math.sin

@Composable
fun ConsoleScreen(
    connectionState: ConnectionState,
    deviceContext: DeviceContext,
    terminalLines: List<TerminalLine>,
    chatMessages: List<ChatMessage>,
    voiceRecording: VoiceRecordingState,
    ttsEnabled: Boolean,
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
    onStartWeChatVoice: () -> Unit,
    onSetVoiceCancelHover: (Boolean) -> Unit,
    onFinishWeChatVoice: () -> Unit,
    onCancelWeChatVoice: () -> Unit,
    onSubmitChatText: (String) -> Unit,
    onConfirmProposal: (ChangeProposal, List<String>) -> Unit,
    onCancelProposal: (String) -> Unit,
    onSaveConfig: (String, String) -> Unit,
    onNewChat: () -> Unit,
    onToggleTts: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    // 0 = AI 对话助手 (default, WeChat-style discuss -> confirm -> CLI card), 1 = 交换机串口终端 (raw CLI)
    var activePane by remember { mutableIntStateOf(0) }
    var voiceInputMode by remember { mutableStateOf(true) } // true = 微信「按住 说话」, false = 文字/键盘语音输入框
    var chatDraft by remember { mutableStateOf("") }
    var manualInput by remember { mutableStateOf("") }
    var showBaudMenu by remember { mutableStateOf(false) }

    val chatListState = rememberLazyListState()
    val terminalListState = rememberLazyListState()
    val chatInputFocus = remember { FocusRequester() }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(chatMessages.size, activePane) {
        if (activePane == 0 && chatMessages.isNotEmpty()) {
            chatListState.animateScrollToItem(chatMessages.lastIndex)
        }
    }

    LaunchedEffect(terminalLines.size, activePane) {
        if (activePane == 1 && terminalLines.isNotEmpty()) {
            terminalListState.animateScrollToItem(terminalLines.lastIndex)
        }
    }

    val isConnected = connectionState is ConnectionState.Connected

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(NocColors.Background)
        ) {
            // 1. Top Connection Header + Status Feedback Banner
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

                        if (isConnected) {
                            IconButton(onClick = onReInitDevice, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.Refresh, contentDescription = "重新探测", tint = NocColors.Cyan, modifier = Modifier.size(18.dp))
                            }
                            Button(
                                onClick = onDisconnect,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = NocColors.Crimson, contentColor = Color.White),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("断开", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = onOpenConnectionDialog,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = NocColors.Emerald, contentColor = Color.White),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text("连接交换机", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    ConnectionResultBanner(
                        connectionState = connectionState,
                        deviceContext = deviceContext,
                        isInitializing = isInitializing,
                        onRetryOrConnect = onOpenConnectionDialog
                    )

                    // Segmented Switch: AI 对话助手 vs 交换机串口终端
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(NocColors.TerminalBg)
                            .border(1.dp, NocColors.Border, RoundedCornerShape(10.dp))
                            .padding(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PaneToggleChip(
                            label = "AI 对话助手",
                            icon = Icons.AutoMirrored.Filled.Chat,
                            selected = activePane == 0,
                            onClick = { activePane = 0 },
                            modifier = Modifier.weight(1f)
                        )
                        PaneToggleChip(
                            label = "交换机终端 (${terminalLines.size})",
                            icon = Icons.Default.Terminal,
                            selected = activePane == 1,
                            onClick = { activePane = 1 },
                            modifier = Modifier.weight(1f)
                        )
                        if (activePane == 0) {
                            Spacer(Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (ttsEnabled) NocColors.Emerald.copy(alpha = 0.18f) else NocColors.SurfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (ttsEnabled) NocColors.Emerald.copy(alpha = 0.7f) else NocColors.Border
                                ),
                                modifier = Modifier.clickable(onClick = onToggleTts)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                                ) {
                                    Icon(
                                        imageVector = if (ttsEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                        contentDescription = if (ttsEnabled) "关闭语音播报" else "开启语音播报",
                                        tint = if (ttsEnabled) NocColors.Emerald else NocColors.TextMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = if (ttsEnabled) "播报" else "静音",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (ttsEnabled) NocColors.Emerald else NocColors.TextMuted
                                    )
                                }
                            }
                            IconButton(onClick = onNewChat, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.AddComment, contentDescription = "新对话", tint = NocColors.TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    if (isInitializing) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = NocColors.Cyan)
                    }
                }
            }

            // Live AI Workflow Progress Strip
            WorkflowStatusBanner(workflowPhase = workflowPhase)

            // 2. Active Pane Body
            if (activePane == 0) {
                // ===== PANE 0: WeChat-Style AI Conversational Assistant =====
                LazyColumn(
                    state = chatListState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(NocColors.Background)
                ) {
                    items(chatMessages, key = { it.id }) { msg ->
                        ChatBubbleItem(
                            message = msg,
                            onConfirmProposal = onConfirmProposal,
                            onCancelProposal = onCancelProposal,
                            onSaveConfig = onSaveConfig,
                            onSwitchToKeyboardVoice = {
                                voiceInputMode = false
                            },
                            onOpenSettings = onNavigateToSettings
                        )
                    }
                }

                // WeChat-style Bottom Input Dock: [ ⌨️/🎙️ ] [ 按住 说话  OR  输入框 + 发送 ]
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
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        // Left Mode Toggle (WeChat style: switch between Voice PTT and Keyboard/Keyboard-Voice)
                        IconButton(
                            onClick = { voiceInputMode = !voiceInputMode },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(NocColors.SurfaceVariant)
                                .border(1.dp, NocColors.Border, CircleShape)
                        ) {
                            Icon(
                                imageVector = if (voiceInputMode) Icons.Default.Keyboard else Icons.Default.KeyboardVoice,
                                contentDescription = if (voiceInputMode) "切换文字输入" else "切换按住说话",
                                tint = NocColors.TextPrimary
                            )
                        }

                        if (voiceInputMode) {
                            // Genuine WeChat Hold-to-Talk Bar with Slide-Up Cancel + Haptic Feedback
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        when {
                                            voiceRecording.cancelHover -> NocColors.Crimson
                                            voiceRecording.active -> NocColors.Emerald
                                            else -> NocColors.SurfaceVariant
                                        }
                                    )
                                    .border(
                                        1.dp,
                                        if (voiceRecording.active) Color.Transparent else NocColors.Cyan.copy(alpha = 0.6f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .pointerInput(hasAudioPermission) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            if (!hasAudioPermission) {
                                                onRequestAudioPermission()
                                                return@awaitEachGesture
                                            }
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onStartWeChatVoice()
                                            val startY = down.position.y
                                            var cancelled = false
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!change.pressed) {
                                                    onFinishWeChatVoice()
                                                    break
                                                }
                                                val dragUp = startY - change.position.y
                                                val shouldCancel = dragUp > 130f
                                                if (shouldCancel != cancelled) {
                                                    cancelled = shouldCancel
                                                    onSetVoiceCancelHover(shouldCancel)
                                                    if (shouldCancel) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            }
                                        }
                                    }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.KeyboardVoice,
                                        contentDescription = null,
                                        tint = if (voiceRecording.active) Color.White else NocColors.Cyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            voiceRecording.cancelHover -> "松开手指，取消发送"
                                            voiceRecording.active -> "松开 结束"
                                            voiceRecording.transcribing -> "正在识别语音..."
                                            else -> "按住 说话"
                                        },
                                        color = if (voiceRecording.active) Color.White else NocColors.TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        } else {
                            // Text / System Keyboard Voice Input Bar
                            OutlinedTextField(
                                value = chatDraft,
                                onValueChange = { chatDraft = it },
                                placeholder = {
                                    Text("输入需求或点键盘语音键跟 AI 探讨...", fontSize = 12.sp, color = NocColors.TextMuted)
                                },
                                singleLine = false,
                                maxLines = 3,
                                textStyle = TextStyle(fontSize = 14.sp, color = NocColors.TextPrimary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        if (chatDraft.isNotBlank()) {
                                            onSubmitChatText(chatDraft)
                                            chatDraft = ""
                                        }
                                    }
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = NocColors.TerminalBg,
                                    unfocusedContainerColor = NocColors.TerminalBg,
                                    focusedBorderColor = NocColors.Cyan,
                                    unfocusedBorderColor = NocColors.Border
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(chatInputFocus)
                            )
                            Button(
                                onClick = {
                                    if (chatDraft.isNotBlank()) {
                                        onSubmitChatText(chatDraft)
                                        chatDraft = ""
                                    }
                                },
                                enabled = chatDraft.isNotBlank(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = NocColors.Emerald, contentColor = Color.White),
                                modifier = Modifier.height(46.dp)
                            ) {
                                Text("发送", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            } else {
                // ===== PANE 1: Pure Raw Switch Console Terminal =====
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
                                text = "交换机串口终端就绪",
                                color = NocColors.Cyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "此处仅显示纯粹的交换机串口 CLI 收发回显（不会被语音对话文字污染），随时可手动敲命令接管：",
                                color = NocColors.TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp
                            )
                            Button(
                                onClick = onQuickConnectUsb,
                                colors = ButtonDefaults.buttonColors(containerColor = NocColors.Emerald, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Cable, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("一键连接有线 USB Console (FT232R)", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onOpenConnectionDialog,
                                border = BorderStroke(1.dp, NocColors.Cyan),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("选择设备 / 接入模拟交换机", color = NocColors.Cyan)
                            }
                        }
                    } else {
                        LazyColumn(
                            state = terminalListState,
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

                // Quick Hardware Keys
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

                // Manual CLI Input
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(NocColors.Surface)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    OutlinedTextField(
                        value = manualInput,
                        onValueChange = { manualInput = it },
                        placeholder = { Text("手动输入 CLI 命令（直接发往交换机）", fontSize = 12.sp, color = NocColors.TextMuted) },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = NocColors.TextPrimary),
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
            }
        }

        // 3. WeChat-Style Floating Center Voice Recording HUD Overlay
        if (voiceRecording.active || voiceRecording.transcribing) {
            WeChatVoiceOverlay(
                state = voiceRecording,
                onCancel = onCancelWeChatVoice
            )
        }
    }
}

@Composable
private fun WeChatVoiceOverlay(
    state: VoiceRecordingState,
    onCancel: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
    ) {
        val accent = when {
            state.cancelHover -> NocColors.Crimson
            state.transcribing -> NocColors.Cyan
            else -> NocColors.Emerald
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = NocColors.Surface.copy(alpha = 0.96f),
            border = BorderStroke(1.5.dp, accent),
            modifier = Modifier
                .widthIn(min = 230.dp, max = 300.dp)
                .padding(horizontal = 20.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp)
            ) {
                if (state.transcribing) {
                    CircularProgressIndicator(color = NocColors.Cyan, modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
                    Text("正在识别语音内容...", color = NocColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("识别完成后将在对话区展示", color = NocColors.TextSecondary, fontSize = 12.sp)
                } else {
                    // Animated 11-bar WeChat Sound Wave
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.height(44.dp)
                    ) {
                        val secs = state.elapsedMs / 1000f
                        for (i in 0 until 11) {
                            val centerFactor = 1f - (kotlin.math.abs(i - 5) / 6f)
                            val wave = (0.55f + 0.45f * sin((secs * 10f + i * 0.8f).toDouble()).toFloat())
                            val targetHeight = if (state.cancelHover) {
                                8.dp
                            } else {
                                (8f + 34f * state.amplitude * centerFactor * wave).dp
                            }
                            val animH by animateDpAsState(targetValue = targetHeight, animationSpec = tween(75), label = "bar$i")
                            Box(
                                modifier = Modifier
                                    .width(5.dp)
                                    .height(animH)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(accent)
                            )
                        }
                    }

                    val sec = (state.elapsedMs / 1000L).toInt()
                    Text(
                        text = String.format("%02d:%02d", sec / 60, sec % 60),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )

                    if (state.partialText.isNotBlank()) {
                        Text(
                            text = state.partialText,
                            color = NocColors.TextPrimary,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Text(
                        text = if (state.cancelHover) "松开手指，取消发送" else "松开发送，手指上滑取消",
                        color = if (state.cancelHover) NocColors.Crimson else NocColors.TextSecondary,
                        fontWeight = if (state.cancelHover) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessage,
    onConfirmProposal: (ChangeProposal, List<String>) -> Unit,
    onCancelProposal: (String) -> Unit,
    onSaveConfig: (String, String) -> Unit,
    onSwitchToKeyboardVoice: () -> Unit,
    onOpenSettings: () -> Unit
) {
    when (message.role) {
        ChatRole.SYSTEM -> {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NocColors.SurfaceVariant
                ) {
                    Text(
                        text = message.text,
                        color = NocColors.TextSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        ChatRole.USER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                    color = NocColors.Emerald.copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, NocColors.Emerald.copy(alpha = 0.6f)),
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        if (message.fromVoice) {
                            Text("🎙 语音识别", fontSize = 10.sp, color = NocColors.Emerald, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                        }
                        Text(
                            text = message.text,
                            color = NocColors.TextPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                    }
                }
            }
        }

        ChatRole.ASSISTANT -> {
            var showRecon by remember(message.id) { mutableStateOf(false) }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                    color = NocColors.Surface,
                    border = BorderStroke(
                        1.dp,
                        when {
                            message.isBlocked -> NocColors.Crimson
                            message.isError -> NocColors.Amber
                            else -> NocColors.Border
                        }
                    ),
                    modifier = Modifier.fillMaxWidth(0.95f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = message.text,
                            color = if (message.isBlocked) NocColors.Crimson else NocColors.TextPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )

                        // Optional collapsible read-only recon steps
                        if (message.reconSteps.isNotEmpty()) {
                            Text(
                                text = if (showRecon) "▾ 收起现网只读侦察记录 (${message.reconSteps.size})" else "▸ 已完成 ${message.reconSteps.size} 步只读侦察（点此查看）",
                                color = NocColors.Cyan,
                                fontSize = 11.sp,
                                modifier = Modifier.clickable { showRecon = !showRecon }
                            )
                            if (showRecon) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(NocColors.TerminalBg)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    message.reconSteps.forEach { step ->
                                        Text("$ ${step.command}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = NocColors.Emerald)
                                        Text(step.outputPreview, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = NocColors.TextMuted)
                                    }
                                }
                            }
                        }

                        // Blocked commands snippet
                        if (message.isBlocked && message.blockedCommands.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NocColors.Crimson.copy(alpha = 0.14f))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = message.blockedCommands.joinToString("\n"),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = NocColors.Crimson
                                )
                            }
                        }

                        // Helpful actions when Xiaomi/OEM system speech fails
                        if (message.suggestKeyboardVoice) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = onSwitchToKeyboardVoice,
                                    border = BorderStroke(1.dp, NocColors.Cyan),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("切到键盘语音输入", color = NocColors.Cyan, fontSize = 12.sp)
                                }
                                Button(
                                    onClick = onOpenSettings,
                                    colors = ButtonDefaults.buttonColors(containerColor = NocColors.Emerald, contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("配置云端语音", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Embedded Editable CLI Proposal Card (Approve / Edit / Cancel right inside Chat!)
                        if (message.proposal != null) {
                            EmbeddedProposalCard(
                                proposal = message.proposal,
                                status = message.proposalStatus,
                                onConfirm = { edited -> onConfirmProposal(message.proposal, edited) },
                                onCancel = { onCancelProposal(message.proposal.id) }
                            )
                        }

                        // Embedded Execution Verification + Save Card
                        if (message.executionResult != null && message.saveCommand != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(NocColors.TerminalBg)
                                    .border(1.dp, NocColors.Emerald.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.CheckCircle, null, tint = NocColors.Emerald, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("自动核验回显", color = NocColors.Emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    text = message.executionResult.verificationOutput.take(500),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = NocColors.TextSecondary
                                )
                                if (message.isSaved) {
                                    Text("✅ 已执行保存配置 (${message.saveCommand})", color = NocColors.Emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                } else {
                                    Button(
                                        onClick = { onSaveConfig(message.saveCommand, message.id) },
                                        colors = ButtonDefaults.buttonColors(containerColor = NocColors.Emerald, contentColor = Color.White),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("立即保存配置 (${message.saveCommand})", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmbeddedProposalCard(
    proposal: ChangeProposal,
    status: ProposalCardStatus,
    onConfirm: (List<String>) -> Unit,
    onCancel: () -> Unit
) {
    var editableText by remember(proposal.id) {
        mutableStateOf(proposal.commands.joinToString("\n"))
    }
    val isCritical = proposal.lldpAnalysis.level == LldpRiskLevel.CRITICAL
    val borderColor = when {
        status == ProposalCardStatus.EXECUTED -> NocColors.Emerald
        status == ProposalCardStatus.CANCELLED -> NocColors.TextMuted
        isCritical -> NocColors.Crimson
        else -> NocColors.Cyan
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = NocColors.TerminalBg),
        border = BorderStroke(1.2.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isCritical) Icons.Default.Warning else Icons.Default.Security,
                    contentDescription = null,
                    tint = borderColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            proposal.isRollback -> "端口回滚命令行"
                            proposal.isCorrection -> "AI 报错自纠 · 修正命令行"
                            else -> "待确认 CLI 变更方案"
                        },
                        color = NocColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Text("${proposal.deviceSummary} · ${proposal.targetInterface}", color = NocColors.Cyan, fontSize = 11.sp)
                }
            }

            if (proposal.lldpAnalysis.level != LldpRiskLevel.NONE) {
                val warnColor = if (isCritical) NocColors.Crimson else NocColors.Amber
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(warnColor.copy(alpha = 0.16f))
                        .border(1.dp, warnColor, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = "${proposal.lldpAnalysis.level.label}\n${proposal.lldpAnalysis.summary}\n${proposal.lldpAnalysis.detectedDevices.joinToString("\n")}",
                        color = warnColor,
                        fontSize = 11.sp
                    )
                }
            }

            if (proposal.rationale.isNotBlank()) {
                Text("说明：${proposal.rationale}", color = NocColors.TextSecondary, fontSize = 11.sp)
            }

            OutlinedTextField(
                value = editableText,
                onValueChange = { if (status == ProposalCardStatus.PENDING) editableText = it },
                enabled = status == ProposalCardStatus.PENDING,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 90.dp, max = 180.dp),
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = NocColors.Cyan,
                    lineHeight = 17.sp
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = NocColors.Background,
                    unfocusedContainerColor = NocColors.Background,
                    disabledContainerColor = NocColors.Background,
                    focusedBorderColor = NocColors.Cyan,
                    unfocusedBorderColor = NocColors.Border
                )
            )

            when (status) {
                ProposalCardStatus.PENDING -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, NocColors.Border)
                        ) {
                            Text("取消/继续聊", color = NocColors.TextPrimary, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val lines = editableText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                onConfirm(lines)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isCritical) NocColors.Crimson else NocColors.Emerald,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Text(if (isCritical) "已知晓风险，确认执行" else "确认下发执行", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
                ProposalCardStatus.EXECUTING -> {
                    Text("⏳ 正在逐行下发至交换机...", color = NocColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                ProposalCardStatus.EXECUTED -> {
                    Text("✅ 已确认并执行完成", color = NocColors.Emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                ProposalCardStatus.CANCELLED -> {
                    Text("⚪ 已取消（未执行）", color = NocColors.TextMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PaneToggleChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) NocColors.Cyan.copy(alpha = 0.2f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, NocColors.Cyan) else null,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp)
        ) {
            Icon(icon, null, tint = if (selected) NocColors.Cyan else NocColors.TextSecondary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) NocColors.Cyan else NocColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WorkflowStatusBanner(workflowPhase: AiWorkflowPhase) {
    when (workflowPhase) {
        is AiWorkflowPhase.ReconRunning -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Purple.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = NocColors.Purple)
                Spacer(Modifier.width(10.dp))
                Text(workflowPhase.statusText, color = NocColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        is AiWorkflowPhase.Executing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Emerald.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = NocColors.Emerald)
                Spacer(Modifier.width(10.dp))
                Text(
                    "正在下发 (${workflowPhase.currentIndex}/${workflowPhase.total}): ${workflowPhase.currentCommand}",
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
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = NocColors.Cyan)
                Spacer(Modifier.width(10.dp))
                Text("正在自动核验 ${workflowPhase.targetInterface} 状态...", color = NocColors.Cyan, fontSize = 12.sp)
            }
        }
        is AiWorkflowPhase.ErrorFixing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NocColors.Amber.copy(alpha = 0.2f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = NocColors.Amber)
                Spacer(Modifier.width(10.dp))
                Text("报错已中止，DeepSeek 正在分析并重新生成修正方案...", color = NocColors.Amber, fontSize = 12.sp)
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
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = NocColors.Amber)
                Spacer(Modifier.width(8.dp))
                Text("⏳ ${connectionState.label}", color = NocColors.Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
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
                TextButton(onClick = onRetryOrConnect, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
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
                Text("⚪ 当前未连接交换机，点击右上角「连接交换机」开始接入", color = NocColors.TextSecondary, fontSize = 11.sp)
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
