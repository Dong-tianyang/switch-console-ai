package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.*
import com.switchconsole.ai.serial.ConsoleOutput
import com.switchconsole.ai.serial.PromptDetector
import com.switchconsole.ai.serial.VendorAdapter
import com.switchconsole.ai.serial.surveyCommands
import com.switchconsole.ai.ui.theme.NocColors

private val TerminalBackground = Color(0xFF101923)
private val TerminalBar = Color(0xFF192633)

@Composable
internal fun TerminalPane(
    lines: List<TerminalLine>, listState: LazyListState, compact: Boolean, device: DeviceContext, isConnected: Boolean, isInitializing: Boolean,
    shortcutBusy: Boolean, onViewConfig: () -> Unit, onPreviousView: () -> Unit, onExportConfig: () -> Unit,
    wrapLines: Boolean, fontSize: Int, onWrap: () -> Unit, onResize: (Int) -> Unit,
    onConnect: () -> Unit, onSendCommand: (String) -> Unit, onEnter: () -> Unit,
    onInterrupt: () -> Unit, onHelp: () -> Unit, onTab: () -> Unit, onClear: () -> Unit, onRollback: () -> Unit
) {
    val ready = isConnected && !isInitializing && !shortcutBusy
    val configAvailable = ready && VendorAdapter.runningConfigCommand(device.vendor) != null &&
        PromptDetector.isCommandReadyPrompt(device.promptMode)
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val secret = device.promptMode in setOf(PromptMode.PASSWORD, PromptMode.LOGIN, PromptMode.CONFIRM_PROMPT)
    val history = remember { mutableStateListOf<String>() }
    var draft by remember(device.promptMode, isConnected, device.hostname) { mutableStateOf(TextFieldValue()) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var toolsOpen by remember { mutableStateOf(false) }
    val suggestions = remember(device.vendor) {
        VendorAdapter.versionCommands(device.vendor).take(1) + surveyCommands(device.vendor).map { it.command }
    }
    fun stage(text: String) { draft = TextFieldValue(text, TextRange(text.length)) }
    fun send() {
        if (!ready) return
        val command = draft.text
        if (command.isEmpty()) {
            onEnter()
        } else {
            if (!secret && command in suggestions) {
                history.remove(command)
                history.add(0, command)
            }
            onSendCommand(command)
        }
        if (compact) {
            keyboard?.hide()
            focusManager.clearFocus()
        }
        draft = TextFieldValue()
    }

    Column(Modifier.fillMaxSize().background(TerminalBackground).testTag("terminal-pane")) {
        if (!compact) Row(
            Modifier.fillMaxWidth().background(TerminalBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("串口终端", fontSize = 13.sp, color = NocColors.TextPrimary, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { onResize(-1) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("A−") }
            TextButton(onClick = { onResize(1) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("A+") }
            TextButton(onClick = onWrap, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (wrapLines) "已换行" else "换行")
            }
            IconButton(onClick = {
                clipboard.setText(AnnotatedString(ConsoleOutput.mask(lines.joinToString("\n") { it.text })))
            }, enabled = lines.isNotEmpty(), modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.ContentCopy, "复制终端")
            }
            Box {
                IconButton(onClick = { toolsOpen = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreVert, "终端工具")
                }
                DropdownMenu(expanded = toolsOpen, onDismissRequest = { toolsOpen = false }) {
                    listOf("Enter" to onEnter, "Ctrl+C" to onInterrupt, "?" to onHelp, "Tab" to onTab,
                        "清屏" to onClear, "回滚上次" to onRollback).forEach { (label, action) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { toolsOpen = false; action() })
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (lines.isEmpty() && !isConnected) {
                TextButton(onClick = onConnect, modifier = Modifier.align(Alignment.Center)) { Text("连接设备") }
            } else {
                val scroll = rememberScrollState()
                SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().then(if (wrapLines) Modifier else Modifier.horizontalScroll(scroll)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        items(lines, key = { it.id }) { line ->
                            Text(line.text, fontFamily = FontFamily.Monospace, fontSize = fontSize.sp,
                                lineHeight = (fontSize + 5).sp, softWrap = wrapLines,
                                color = when (line.type) {
                                    TerminalLineType.TX -> NocColors.Cyan
                                    TerminalLineType.ERROR -> NocColors.Crimson
                                    TerminalLineType.WARNING -> NocColors.Amber
                                    TerminalLineType.RX -> NocColors.TextPrimary
                                    else -> NocColors.TextMuted
                                })
                        }
                    }
                }
            }
        }

        if (!compact) {
            if (shortcutBusy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            Row(
                Modifier.fillMaxWidth().background(TerminalBar)
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(onClick = onViewConfig, enabled = configAvailable) { Text("查看当前配置", fontSize = 12.sp) }
                TextButton(
                    onClick = onPreviousView,
                    enabled = ready && device.promptMode == PromptMode.CONFIG &&
                        VendorAdapter.previousViewCommand(device.vendor) != null
                ) { Text("返回上一级", fontSize = 12.sp) }
                TextButton(onClick = onExportConfig, enabled = configAvailable) { Text("保存到本机", fontSize = 12.sp) }
            }
        }

        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).background(TerminalBar).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            val prompt = device.rawPrompt.takeIf { !secret && it.isNotBlank() }
            if (prompt != null) Text(prompt, color = NocColors.Emerald, fontFamily = FontFamily.Monospace,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 114.dp))
            BasicTextField(
                value = draft, onValueChange = { draft = it }, singleLine = true,
                textStyle = TextStyle(color = NocColors.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                cursorBrush = SolidColor(NocColors.Cyan), modifier = Modifier.weight(1f).testTag("terminal-input"),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Send,
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii, showKeyboardOnFocus = true),
                visualTransformation = if (device.promptMode == PromptMode.PASSWORD) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardActions = KeyboardActions(onSend = { send() }),
                decorationBox = { field ->
                    Box(Modifier.padding(vertical = 10.dp)) {
                        if (draft.text.isEmpty()) Text(
                            if (device.promptMode == PromptMode.PASSWORD) "输入登录密码" else "输入命令",
                            color = NocColors.TextMuted, fontSize = 13.sp
                        )
                        field()
                    }
                }
            )
            if (!secret) {
                Box {
                    IconButton(onClick = { historyOpen = true }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.History, "常用命令和历史")
                    }
                    DropdownMenu(expanded = historyOpen, onDismissRequest = { historyOpen = false }) {
                        val matching = (history + suggestions).distinct().filter { it.startsWith(draft.text, true) }
                        (matching.ifEmpty { history + suggestions }).distinct().forEach { command ->
                            DropdownMenuItem(text = { Text(command, fontFamily = FontFamily.Monospace) },
                                onClick = { stage(command); historyOpen = false })
                        }
                    }
                }
            }
            IconButton(onClick = { send() }, enabled = ready, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.Send, "发送 CLI")
            }
        }
    }
}
