package com.switchconsole.ai

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.switchconsole.ai.model.AiWorkflowPhase
import com.switchconsole.ai.model.ConnectionState
import com.switchconsole.ai.ui.MainViewModel
import com.switchconsole.ai.ui.components.ChangeConfirmationDialog
import com.switchconsole.ai.ui.components.ConnectionDialog
import com.switchconsole.ai.ui.components.ExecutionCompletedDialog
import com.switchconsole.ai.ui.components.ReadonlyResultDialog
import com.switchconsole.ai.ui.components.SafetyBlockedDialog
import com.switchconsole.ai.ui.screens.AuditLogScreen
import com.switchconsole.ai.ui.screens.ConsoleScreen
import com.switchconsole.ai.ui.screens.SettingsScreen
import com.switchconsole.ai.ui.screens.SnapshotsScreen
import com.switchconsole.ai.ui.theme.NocColors
import com.switchconsole.ai.ui.theme.SwitchConsoleTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val usbEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> handleUsbAttachedIntent(intent)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    viewModel.refreshDevices()
                    viewModel.disconnect()
                    viewModel.showToast("USB 串口线已拔出")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Android 15 (Xiaomi 15 / HyperOS 2) & modern Android Edge-to-Edge full-screen dark bars
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // RECEIVER_EXPORTED guarantees reliable system USB attach/detach delivery on Android 14/15 (HyperOS/ColorOS/OneUI)
        ContextCompat.registerReceiver(
            this,
            usbEventReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )

        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            handleUsbAttachedIntent(intent)
        }

        setContent {
            SwitchConsoleTheme {
                val connState by viewModel.connectionState.collectAsState()
                LaunchedEffect(connState) {
                    if (connState is ConnectionState.Connected) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
                SwitchConsoleApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            handleUsbAttachedIntent(intent)
        }
    }

    private fun handleUsbAttachedIntent(intent: Intent) {
        viewModel.refreshDevices()
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
        if (device != null) {
            viewModel.showToast("检测到 USB 串口线插入，正在自动连接...")
            viewModel.connectUsb(deviceId = device.deviceId)
        } else {
            viewModel.showToast("检测到 USB 串口线已插入，正在自动扫描连接...")
            viewModel.connectUsb()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(usbEventReceiver) }
    }
}

@Composable
private fun SwitchConsoleApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val connectionState by viewModel.connectionState.collectAsState()
    val deviceContext by viewModel.deviceContext.collectAsState()
    val terminalLines by viewModel.terminalLines.collectAsState()
    val isInitializing by viewModel.isInitializing.collectAsState()
    val workflowPhase by viewModel.workflowPhase.collectAsState()
    val llmConfig by viewModel.llmConfig.collectAsState()
    val snapshots by viewModel.snapshots.collectAsState()
    val auditEntries by viewModel.auditEntries.collectAsState()
    val usbDevices by viewModel.usbDevices.collectAsState()
    val btDevices by viewModel.btDevices.collectAsState()
    val toastMsg by viewModel.toastMessage.collectAsState()
    val llmTestStatus by viewModel.llmTestStatus.collectAsState()
    val compatReport = remember { viewModel.inspectDeviceCompat() }

    var currentTab by remember { mutableIntStateOf(0) }
    var showConnectionDialog by remember { mutableStateOf(false) }

    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        if (!granted) {
            viewModel.showToast("未授予麦克风权限，无法使用语音识别，可使用「AI文字」或手动终端。")
        }
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.refreshDevices()
    }

    // Fallback system voice dialog for Chinese ROMs (Xiaomi HyperOS / Huawei HarmonyOS) without inline SpeechRecognizer
    val fallbackVoiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim().orEmpty()
            if (text.isNotBlank()) {
                viewModel.submitNaturalLanguageInstruction(text)
            }
        }
    }

    LaunchedEffect(toastMsg) {
        if (!toastMsg.isNullOrBlank()) {
            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    Scaffold(
        containerColor = NocColors.Background,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            NavigationBar(containerColor = NocColors.Surface) {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = "终端") },
                    label = { Text("终端", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Default.Restore, contentDescription = "快照") },
                    label = { Text("快照 (${snapshots.size})", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
                    icon = { Icon(Icons.Default.History, contentDescription = "审计") },
                    label = { Text("审计", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = currentTab == 3,
                    onClick = { currentTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                    label = { Text("设置", fontSize = 11.sp) }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            when (currentTab) {
                0 -> ConsoleScreen(
                    connectionState = connectionState,
                    deviceContext = deviceContext,
                    terminalLines = terminalLines,
                    isInitializing = isInitializing,
                    workflowPhase = workflowPhase,
                    hasAudioPermission = hasAudioPermission,
                    onRequestAudioPermission = {
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOpenConnectionDialog = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                        ) {
                            btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                        viewModel.refreshDevices()
                        showConnectionDialog = true
                    },
                    onQuickConnectUsb = {
                        viewModel.refreshDevices()
                        viewModel.connectUsb()
                    },
                    onDisconnect = { viewModel.disconnect() },
                    onSwitchBaudRate = { viewModel.switchBaudRate(it) },
                    onReInitDevice = { viewModel.reInitializeDevice() },
                    onSendManualCommand = { viewModel.sendManualCommand(it) },
                    onSendEnter = { viewModel.sendEnter() },
                    onSendCtrlC = { viewModel.sendCtrlC() },
                    onSendQuestionMark = { viewModel.sendQuestionMark() },
                    onSendTab = { viewModel.sendTab() },
                    onClearTerminal = { viewModel.clearTerminal() },
                    onTriggerLatestRollback = { viewModel.triggerLatestRollback() },
                    onStartVoice = {
                        viewModel.startVoiceListening { fallbackIntent ->
                            runCatching {
                                fallbackVoiceLauncher.launch(fallbackIntent)
                            }.onFailure {
                                viewModel.showToast("当前系统未安装内置语音引擎，请点击右下角「AI文字」并配合输入法语音输入。")
                            }
                        }
                    },
                    onStopVoice = { viewModel.stopVoiceListening() },
                    onSubmitAiText = { viewModel.submitNaturalLanguageInstruction(it) }
                )

                1 -> SnapshotsScreen(
                    snapshots = snapshots,
                    onTriggerRollback = { snap ->
                        currentTab = 0
                        viewModel.triggerRollback(snap)
                    },
                    onDeleteSnapshot = { viewModel.deleteSnapshot(it) }
                )

                2 -> AuditLogScreen(
                    entries = auditEntries,
                    onExportLogs = { dateFilter ->
                        val intent = viewModel.buildExportAuditIntent(dateFilter)
                        if (intent != null) {
                            context.startActivity(Intent.createChooser(intent, "导出 SwitchConsole AI 审计日志"))
                        } else {
                            viewModel.showToast("导出日志失败")
                        }
                    },
                    onClearLogs = { viewModel.clearAuditLogs() }
                )

                3 -> SettingsScreen(
                    config = llmConfig,
                    testStatus = llmTestStatus,
                    compatReport = compatReport,
                    onSave = { viewModel.saveLlmConfig(it) },
                    onTestConnection = { viewModel.testLlmConnection(it) }
                )
            }
        }
    }

    // ---- Modal Dialogs Driven by Workflow State ----
    if (showConnectionDialog) {
        ConnectionDialog(
            connectionState = connectionState,
            usbDevices = usbDevices,
            btDevices = btDevices,
            defaultBaudRate = llmConfig.defaultBaudRate,
            onRefresh = { viewModel.refreshDevices() },
            onConnectUsb = { devId, baud -> viewModel.connectUsb(devId, baud) },
            onConnectMock = { profile -> viewModel.connectMockSwitch(profile) },
            onConnectBluetooth = { addr -> viewModel.connectBluetooth(addr) },
            onDisconnect = { viewModel.disconnect() },
            onDismiss = { showConnectionDialog = false }
        )
    }

    when (val phase = workflowPhase) {
        is AiWorkflowPhase.ProposingChange -> {
            ChangeConfirmationDialog(
                proposal = phase.proposal,
                reconSteps = phase.reconSteps,
                onConfirm = { editedCommands ->
                    viewModel.confirmProposal(phase.proposal, editedCommands)
                },
                onCancel = { viewModel.cancelProposal() }
            )
        }

        is AiWorkflowPhase.ExecutionCompleted -> {
            ExecutionCompletedDialog(
                result = phase.result,
                saveCommand = phase.saveCommand,
                onSaveConfig = { viewModel.executeSave(phase.saveCommand) },
                onSkipSave = { viewModel.dismissWorkflowDialog() },
                onSpeak = { viewModel.speakText(it) }
            )
        }

        is AiWorkflowPhase.ReadonlyResult -> {
            ReadonlyResultDialog(
                utterance = phase.utterance,
                summary = phase.summary,
                spokenSummary = phase.spokenSummary,
                details = phase.details,
                reconSteps = phase.reconSteps,
                onSpeak = { viewModel.speakText(it) },
                onDismiss = { viewModel.dismissWorkflowDialog() }
            )
        }

        is AiWorkflowPhase.Blocked -> {
            SafetyBlockedDialog(
                title = phase.title,
                reason = phase.reason,
                blockedCommands = phase.blockedCommands,
                onDismiss = { viewModel.dismissWorkflowDialog() }
            )
        }

        is AiWorkflowPhase.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissWorkflowDialog() },
                containerColor = NocColors.Surface,
                title = { Text("提示", color = NocColors.Amber) },
                text = { Text(phase.message, color = NocColors.TextPrimary) },
                confirmButton = {
                    Button(onClick = { viewModel.dismissWorkflowDialog() }) {
                        Text("确定")
                    }
                }
            )
        }

        else -> Unit
    }
}
