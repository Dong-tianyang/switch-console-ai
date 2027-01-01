package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.TextFieldValue
import com.switchconsole.ai.model.SwitchVendor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.serial.PortSurvey
import com.switchconsole.ai.model.ChangeProposal
import com.switchconsole.ai.model.ChatMessage
import com.switchconsole.ai.model.ChatRole
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.model.DeviceContext
import com.switchconsole.ai.model.LldpRiskLevel
import com.switchconsole.ai.model.ProposalCardStatus
import com.switchconsole.ai.model.SerialConfig
import com.switchconsole.ai.model.TerminalLine
import com.switchconsole.ai.model.VoiceRecordingState
import com.switchconsole.ai.ui.theme.WorkbenchColors
import com.switchconsole.ai.ui.theme.SwitchConsoleTheme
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
    onTranscriptConsumed: () -> Unit,
    onOpenSnapshots: () -> Unit,
    onOpenAudit: () -> Unit,
    onOpenSettings: () -> Unit,
    portSurvey: PortSurvey,
    onSurvey: (Boolean) -> Unit,
    onPortDetail: (String) -> Unit,
    onShareSurvey: () -> Unit
) {
    // 0 = AI 对话助手 (default, WeChat-style discuss -> confirm -> CLI card), 1 = 交换机串口终端 (raw CLI)
    var activePane by rememberSaveable { mutableIntStateOf(0) }
    var terminalOnly by rememberSaveable { mutableStateOf(false) }
    var sideTab by rememberSaveable { mutableIntStateOf(0) }
    var showTools by remember { mutableStateOf(false) }
    var wrapLines by rememberSaveable { mutableStateOf(false) }
    var terminalFont by rememberSaveable { mutableIntStateOf(13) }
    var voiceInputMode by remember { mutableStateOf(false) } // true = 微信「按住 说话」, false = 文字/键盘语音输入框
    var chatDraft by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    fun stageRequest(text: String) {
        chatDraft = TextFieldValue(text, selection = TextRange(text.length))
    }
    var showBaudMenu by remember { mutableStateOf(false) }

    val chatListState = rememberLazyListState()
    val terminalListState = rememberLazyListState()
    val chatInputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun sendChat() {
        val text = chatDraft.text
        if (text.isBlank() || isInitializing) return
        keyboard?.hide()
        focusManager.clearFocus()
        chatDraft = TextFieldValue()
        onSubmitChatText(text)
    }
    var requestChatKeyboard by remember { mutableStateOf(false) }
    LaunchedEffect(requestChatKeyboard, activePane, voiceInputMode) {
        if (requestChatKeyboard && !voiceInputMode) {
            chatInputFocus.requestFocus()
            keyboard?.show()
            requestChatKeyboard = false
        }
    }
    LaunchedEffect(voiceRecording.transcript) {
        val text = voiceRecording.transcript
        if (text.isNotBlank()) {
            stageRequest(chatDraft.text + text)
            voiceInputMode = false
            onTranscriptConsumed()
        }
    }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(chatMessages.lastOrNull()?.id, activePane) {
        if (chatMessages.isNotEmpty()) {
            chatListState.animateScrollToItem(chatMessages.lastIndex)
        }
    }

    LaunchedEffect(terminalLines.lastOrNull()?.id, activePane) {
        if (terminalLines.isNotEmpty()) {
            terminalListState.scrollToItem(terminalLines.lastIndex)
        }
    }

    val isConnected = connectionState is ConnectionState.Connected

    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val sidebarWidth = (maxWidth * 0.31f).coerceIn(258.dp, 440.dp)
        val compact = maxHeight < 280.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(WorkbenchColors.Background)
        ) {
            if (!imeVisible || !compact) Surface(
                color = WorkbenchColors.Surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = if (compact) 0.dp else 5.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.weight(1f).clickable { onOpenConnectionDialog() }.padding(vertical = 6.dp)) {
                            Text(if (isConnected) deviceContext.model.takeUnless { it == "未探测" }.orEmpty().ifBlank { deviceContext.hostname.ifBlank { "交换机" } } else "设备连接",
                                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = WorkbenchColors.TextPrimary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(when (connectionState) {
                                is ConnectionState.Connected -> connectionState.label.substringBefore(" /") + "  ·  " + deviceContext.promptMode.label
                                is ConnectionState.Connecting -> "正在连接…"
                                is ConnectionState.Error -> "连接失败，轻触重试"
                                else -> "USB、蓝牙或模拟设备"
                            }, color = if (isConnected && !com.switchconsole.ai.serial.PromptDetector.isCommandReadyPrompt(deviceContext.promptMode)) WorkbenchColors.Amber else WorkbenchColors.TextSecondary,
                                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        if (wide) {
                            TextButton(onClick = { terminalOnly = !terminalOnly }) {
                                Text(if (terminalOnly) "显示侧栏" else "全屏终端")
                            }
                        }
                        if (wide) {
                            Box {
                                TextButton(onClick = { showTools = true }) { Text("工具") }
                                DropdownMenu(expanded = showTools, onDismissRequest = { showTools = false }) {
                                    DropdownMenuItem(text = { Text("快照") }, onClick = { showTools = false; onOpenSnapshots() })
                                    DropdownMenuItem(text = { Text("审计") }, onClick = { showTools = false; onOpenAudit() })
                                    DropdownMenuItem(text = { Text("设置") }, onClick = { showTools = false; onOpenSettings() })
                                }
                            }
                        }
                        Box {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = WorkbenchColors.SurfaceVariant,
                                border = BorderStroke(1.dp, WorkbenchColors.Border),
                                modifier = Modifier.clickable { showBaudMenu = true }
                            ) {
                                Text(
                                    text = "${deviceContext.detectedBaudRate}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = WorkbenchColors.Cyan,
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
                                Icon(Icons.Default.Refresh, contentDescription = "重新探测", tint = WorkbenchColors.Cyan, modifier = Modifier.size(18.dp))
                            }
                            Button(
                                onClick = onDisconnect,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = WorkbenchColors.Crimson),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("断开", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = onOpenConnectionDialog,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = WorkbenchColors.Cyan, contentColor = Color.White),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text("连接交换机", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (connectionState is ConnectionState.Error) {
                        ConnectionResultBanner(connectionState, deviceContext, isInitializing, onOpenConnectionDialog)
                    }
                    if (!wide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        PaneToggleChip("对话", Icons.AutoMirrored.Filled.Chat, activePane == 0, { activePane = 0 }, Modifier.weight(1f))
                        PaneToggleChip("终端", Icons.Default.Terminal, activePane == 1, { activePane = 1 }, Modifier.weight(1f))
                        if (activePane == 0) {
                            IconButton(onClick = onToggleTts) {
                                Icon(if (ttsEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                    if (ttsEnabled) "关闭播报" else "开启播报", tint = WorkbenchColors.TextSecondary)
                            }
                            IconButton(onClick = onNewChat) {
                                Icon(Icons.Default.AddComment, "新对话", tint = WorkbenchColors.TextSecondary)
                            }
                        }
                    }
                    if (isInitializing) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp).testTag("initializing-console"), color = WorkbenchColors.Cyan)
                    }
                }
            }

            // Live AI Workflow Progress Strip
            if (!compact) WorkflowStatusBanner(workflowPhase = workflowPhase)

            val assistant: @Composable ColumnScope.() -> Unit = {
                LazyColumn(
                    state = chatListState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(WorkbenchColors.Background).testTag("assistant-thread")
                ) {
                    items(chatMessages, key = { it.id }) { msg ->
                        ChatBubbleItem(
                            message = msg,
                            onConfirmProposal = onConfirmProposal,
                            onCancelProposal = onCancelProposal,
                            onSaveConfig = onSaveConfig,
                        )
                    }
                }

                if (!compact && !imeVisible && !voiceInputMode && deviceContext.vendor == SwitchVendor.HUAWEI &&
                    com.switchconsole.ai.serial.PromptDetector.isCommandReadyPrompt(deviceContext.promptMode)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { stageRequest("查看 Console 口认证方式") }) {
                            Text("查看串口认证")
                        }
                        TextButton(onClick = { stageRequest("取消 Console 口登录密码") }) {
                            Text("取消串口密码")
                        }
                    }
                }

                Surface(
                    color = WorkbenchColors.Surface,
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        IconButton(
                            onClick = {
                                voiceInputMode = !voiceInputMode
                                if (voiceInputMode) keyboard?.hide() else requestChatKeyboard = true
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(WorkbenchColors.SurfaceVariant)
                                .border(1.dp, WorkbenchColors.Border, CircleShape)
                        ) {
                            Icon(
                                imageVector = if (voiceInputMode) Icons.Default.Keyboard else Icons.Default.KeyboardVoice,
                                contentDescription = if (voiceInputMode) "切换文字输入" else "切换按住说话",
                                tint = WorkbenchColors.TextPrimary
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
                                            voiceRecording.cancelHover -> WorkbenchColors.Crimson
                                            voiceRecording.active -> WorkbenchColors.Emerald
                                            else -> WorkbenchColors.SurfaceVariant
                                        }
                                    )
                                    .border(
                                        1.dp,
                                        if (voiceRecording.active) Color.Transparent else WorkbenchColors.Cyan.copy(alpha = 0.6f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .pointerInput(hasAudioPermission, voiceRecording.transcribing) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            if (!hasAudioPermission) {
                                                onRequestAudioPermission()
                                                return@awaitEachGesture
                                            }
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (voiceRecording.transcribing) return@awaitEachGesture
                                            onStartWeChatVoice()
                                            try {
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
                                                    val shouldCancel = dragUp > 48.dp.toPx()
                                                    if (shouldCancel != cancelled) {
                                                        cancelled = shouldCancel
                                                        onSetVoiceCancelHover(shouldCancel)
                                                        if (shouldCancel) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                    }
                                                }
                                            } finally {
                                                onCancelWeChatVoice()
                                            }
                                        }
                                    }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.KeyboardVoice,
                                        contentDescription = null,
                                        tint = if (voiceRecording.active) Color.White else WorkbenchColors.Cyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            voiceRecording.cancelHover -> "松开取消录音"
                                            voiceRecording.active -> "松开转文字"
                                            voiceRecording.transcribing -> "正在识别语音..."
                                            else -> "按住 说话"
                                        },
                                        color = if (voiceRecording.active) Color.White else WorkbenchColors.TextPrimary,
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
                                placeholder = { Text("询问交换机", fontSize = 12.sp, color = WorkbenchColors.TextMuted) },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 14.sp, color = WorkbenchColors.TextPrimary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, showKeyboardOnFocus = true),
                                keyboardActions = KeyboardActions(
                                    onSend = { sendChat() }
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = WorkbenchColors.TerminalBg,
                                    unfocusedContainerColor = WorkbenchColors.TerminalBg,
                                    focusedBorderColor = WorkbenchColors.Cyan,
                                    unfocusedBorderColor = WorkbenchColors.Border
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(chatInputFocus).testTag("assistant-input")
                            )
                            Button(
                                onClick = ::sendChat,
                                enabled = chatDraft.text.isNotBlank() && !isInitializing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = WorkbenchColors.Cyan, contentColor = Color.White),
                                modifier = Modifier.height(46.dp)
                            ) {
                                Text("发送", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            val terminal: @Composable () -> Unit = {
                SwitchConsoleTheme {
                TerminalPane(
                    lines = terminalLines, listState = terminalListState, compact = imeVisible && compact,
                    device = deviceContext, isConnected = isConnected, isInitializing = isInitializing,
                    wrapLines = wrapLines, fontSize = terminalFont,
                    onWrap = { wrapLines = !wrapLines },
                    onResize = { terminalFont = (terminalFont + it).coerceIn(10, 24) },
                    onConnect = onOpenConnectionDialog, onSendCommand = onSendManualCommand,
                    onEnter = onSendEnter, onInterrupt = onSendCtrlC, onHelp = onSendQuestionMark,
                    onTab = onSendTab, onClear = onClearTerminal, onRollback = onTriggerLatestRollback
                )
                }
            }
            if (wide) {
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    Box(Modifier.weight(1f).fillMaxHeight()) { terminal() }
                    if (!terminalOnly) {
                        Column(
                            Modifier.width(sidebarWidth)
                                .fillMaxHeight().background(WorkbenchColors.Surface)
                        ) {
                            if (!imeVisible || !compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                listOf("助手", "端口", "记录").forEachIndexed { index, label ->
                                    TextButton(onClick = { sideTab = index }, modifier = Modifier.weight(1f)) {
                                        Text(label, color = if (sideTab == index) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary,
                                            fontWeight = if (sideTab == index) FontWeight.Bold else FontWeight.Normal)
                                    }
                                }
                                if (sideTab == 0) {
                                    IconButton(onClick = onToggleTts, modifier = Modifier.size(32.dp)) {
                                        Icon(if (ttsEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff, "切换播报", tint = WorkbenchColors.TextSecondary)
                                    }
                                    IconButton(onClick = onNewChat, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.AddComment, "新对话", tint = WorkbenchColors.TextSecondary)
                                    }
                                }
                            }
                            when (sideTab) {
                                0 -> assistant()
                                1 -> PortSurveyPane(
                                    portSurvey,
                                    isConnected && !isInitializing &&
                                        com.switchconsole.ai.serial.PromptDetector.isCommandReadyPrompt(deviceContext.promptMode),
                                    onSurvey, onPortDetail, onShareSurvey
                                )
                                else -> SessionRecords(terminalLines, onOpenAudit)
                            }
                        }
                    }
                }
            } else if (activePane == 0) {
                assistant()
            } else {
                Box(Modifier.weight(1f)) { terminal() }
            }
        }

        // 3. WeChat-Style Floating Center Voice Recording HUD Overlay
        if (voiceRecording.active || voiceRecording.transcribing) {
            WeChatVoiceOverlay(
                state = voiceRecording
            )
        }
    }
}

@Composable
private fun WeChatVoiceOverlay(
    state: VoiceRecordingState
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
    ) {
        val accent = when {
            state.cancelHover -> WorkbenchColors.Crimson
            state.transcribing -> WorkbenchColors.Cyan
            else -> WorkbenchColors.Emerald
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = WorkbenchColors.Surface.copy(alpha = 0.96f),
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
                    CircularProgressIndicator(color = WorkbenchColors.Cyan, modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
                    Text("正在离线识别，首次加载需要一点时间…", color = WorkbenchColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("识别后请核对文字，再点发送", color = WorkbenchColors.TextSecondary, fontSize = 12.sp)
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

                    Text(
                        text = if (state.cancelHover) "松开取消录音" else "松开转文字，上滑取消",
                        color = if (state.cancelHover) WorkbenchColors.Crimson else WorkbenchColors.TextSecondary,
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
) {
    when (message.role) {
        ChatRole.SYSTEM -> {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = WorkbenchColors.SurfaceVariant
                ) {
                    Text(
                        text = message.text,
                        color = WorkbenchColors.TextSecondary,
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
                    color = WorkbenchColors.Cyan.copy(alpha = 0.14f),
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        if (message.fromVoice) {
                            Text("语音识别", fontSize = 10.sp, color = WorkbenchColors.Emerald, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                        }
                        Text(
                            text = message.text,
                            color = WorkbenchColors.TextPrimary,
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
                    color = WorkbenchColors.Surface,
                    border = BorderStroke(
                        1.dp,
                        when {
                            message.isBlocked -> WorkbenchColors.Crimson
                            message.isError -> WorkbenchColors.Amber
                            else -> WorkbenchColors.Border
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
                            color = if (message.isBlocked) WorkbenchColors.Crimson else WorkbenchColors.TextPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )

                        // Optional collapsible read-only recon steps
                        if (message.reconSteps.isNotEmpty()) {
                            Text(
                                text = if (showRecon) "▾ 收起现网只读侦察记录 (${message.reconSteps.size})" else "▸ 已完成 ${message.reconSteps.size} 步只读侦察（点此查看）",
                                color = WorkbenchColors.Cyan,
                                fontSize = 11.sp,
                                modifier = Modifier.clickable { showRecon = !showRecon }
                            )
                            if (showRecon) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(WorkbenchColors.TerminalBg)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    message.reconSteps.forEach { step ->
                                        Text("$ ${step.command}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = WorkbenchColors.Emerald)
                                        Text(step.outputPreview, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = WorkbenchColors.TextMuted)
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
                                    .background(WorkbenchColors.Crimson.copy(alpha = 0.14f))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = message.blockedCommands.joinToString("\n"),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = WorkbenchColors.Crimson
                                )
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
                                    .background(WorkbenchColors.TerminalBg)
                                    .border(1.dp, WorkbenchColors.Emerald.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.CheckCircle, null, tint = WorkbenchColors.Emerald, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("自动核验回显", color = WorkbenchColors.Emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    text = message.executionResult.verificationOutput.take(500),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = WorkbenchColors.TextSecondary
                                )
                                if (message.isSaved) {
                                    Text("已执行保存配置 (${message.saveCommand})", color = WorkbenchColors.Emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                } else {
                                    Button(
                                        onClick = { onSaveConfig(message.saveCommand, message.id) },
                                        colors = ButtonDefaults.buttonColors(containerColor = WorkbenchColors.Emerald, contentColor = Color.White),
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
        status == ProposalCardStatus.EXECUTED -> WorkbenchColors.Emerald
        status == ProposalCardStatus.FAILED -> WorkbenchColors.Crimson
        status == ProposalCardStatus.CANCELLED -> WorkbenchColors.TextMuted
        isCritical -> WorkbenchColors.Crimson
        else -> WorkbenchColors.Cyan
    }

    var showReview by rememberSaveable(proposal.id) { mutableStateOf(false) }
    if (status == ProposalCardStatus.PENDING) {
        OutlinedButton(
            onClick = { showReview = true },
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth()
        ) { Text("核对命令") }
    }
    if (status == ProposalCardStatus.PENDING && !showReview) return

    val card: @Composable () -> Unit = {
        Card(
            colors = CardDefaults.cardColors(containerColor = WorkbenchColors.TerminalBg),
            border = BorderStroke(1.2.dp, borderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.then(if (showReview) Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                                color = WorkbenchColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text("${proposal.deviceSummary} · ${proposal.targetInterface}", color = WorkbenchColors.Cyan, fontSize = 11.sp)
                        }
                    }

                    if (proposal.lldpAnalysis.level != LldpRiskLevel.NONE) {
                        val warnColor = if (isCritical) WorkbenchColors.Crimson else WorkbenchColors.Amber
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
                        Text("说明：${proposal.rationale}", color = WorkbenchColors.TextSecondary, fontSize = 11.sp)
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
                            color = WorkbenchColors.Cyan,
                            lineHeight = 17.sp
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = WorkbenchColors.Background,
                            unfocusedContainerColor = WorkbenchColors.Background,
                            disabledContainerColor = WorkbenchColors.Background,
                            focusedBorderColor = WorkbenchColors.Cyan,
                            unfocusedBorderColor = WorkbenchColors.Border
                        )
                    )

                }
                when (status) {
                    ProposalCardStatus.PENDING -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { showReview = false; onCancel() },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                border = BorderStroke(1.dp, WorkbenchColors.Border)
                            ) {
                                Text("取消/继续聊", color = WorkbenchColors.TextPrimary, fontSize = 12.sp)
                            }
                            Button(
                                onClick = {
                                    val lines = editableText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                    showReview = false
                                    onConfirm(lines)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isCritical) WorkbenchColors.Crimson else WorkbenchColors.Emerald,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.weight(1.3f)
                            ) {
                                Text(if (isCritical) "已知晓风险，确认执行" else "确认下发执行", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                    ProposalCardStatus.EXECUTING -> {
                        Text("正在逐行下发至交换机...", color = WorkbenchColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    ProposalCardStatus.EXECUTED -> {
                        Text("已确认并执行完成", color = WorkbenchColors.Emerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    ProposalCardStatus.FAILED -> {
                        Text("命令已下发，但核验或执行失败", color = WorkbenchColors.Crimson, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    ProposalCardStatus.CANCELLED -> {
                        Text("已取消（未执行）", color = WorkbenchColors.TextMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
    if (status == ProposalCardStatus.PENDING) {
        Dialog(onDismissRequest = { showReview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.widthIn(max = 580.dp)) { card() }
            }
        }
    } else {
        card()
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
        color = if (selected) WorkbenchColors.Cyan.copy(alpha = 0.2f) else Color.Transparent,
        
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp)
        ) {
            Icon(icon, null, tint = if (selected) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) WorkbenchColors.Cyan else WorkbenchColors.TextSecondary,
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
                    .background(WorkbenchColors.Purple.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = WorkbenchColors.Purple)
                Spacer(Modifier.width(10.dp))
                Text(workflowPhase.statusText, color = WorkbenchColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        is AiWorkflowPhase.Executing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(WorkbenchColors.Emerald.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = WorkbenchColors.Emerald)
                Spacer(Modifier.width(10.dp))
                Text(
                    "正在下发 (${workflowPhase.currentIndex}/${workflowPhase.total}): ${workflowPhase.currentCommand}",
                    color = WorkbenchColors.Emerald,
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
                    .background(WorkbenchColors.Cyan.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = WorkbenchColors.Cyan)
                Spacer(Modifier.width(10.dp))
                Text("正在自动核验 ${workflowPhase.targetInterface} 状态...", color = WorkbenchColors.Cyan, fontSize = 12.sp)
            }
        }
        is AiWorkflowPhase.ErrorFixing -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(WorkbenchColors.Amber.copy(alpha = 0.2f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = WorkbenchColors.Amber)
                Spacer(Modifier.width(10.dp))
                Text("报错已中止，DeepSeek 正在分析并重新生成修正方案...", color = WorkbenchColors.Amber, fontSize = 12.sp)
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
                "串口已连接 (${connectionState.baudRate} 8N1)，正在自动识别交换机型号..."
            } else {
                "连接成功 · ${deviceContext.summaryLabel} (${connectionState.baudRate} 8N1)"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(WorkbenchColors.Emerald.copy(alpha = 0.14f))
                    .border(1.dp, WorkbenchColors.Emerald.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = statusText,
                    color = WorkbenchColors.Emerald,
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
                    .background(WorkbenchColors.Amber.copy(alpha = 0.14f))
                    .border(1.dp, WorkbenchColors.Amber.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = WorkbenchColors.Amber)
                Spacer(Modifier.width(8.dp))
                Text("${connectionState.label}", color = WorkbenchColors.Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        is ConnectionState.Error -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(WorkbenchColors.Crimson.copy(alpha = 0.16f))
                    .border(1.dp, WorkbenchColors.Crimson, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "❌ 连接失败：${connectionState.message}",
                    color = WorkbenchColors.Crimson,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRetryOrConnect, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("重试", color = WorkbenchColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        is ConnectionState.Disconnected -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(WorkbenchColors.SurfaceVariant)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text("当前未连接交换机，点击右上角「连接交换机」开始接入", color = WorkbenchColors.TextSecondary, fontSize = 11.sp)
            }
        }
    }
}
