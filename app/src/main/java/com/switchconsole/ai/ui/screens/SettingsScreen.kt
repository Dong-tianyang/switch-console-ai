package com.switchconsole.ai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.switchconsole.ai.model.LlmConfig
import com.switchconsole.ai.model.SerialConfig
import com.switchconsole.ai.ui.theme.NocColors
import com.switchconsole.ai.util.DeviceCompatHelper
import com.switchconsole.ai.util.DeviceCompatReport

@Composable
fun SettingsScreen(
    config: LlmConfig,
    testStatus: String?,
    compatReport: DeviceCompatReport? = null,
    onSave: (LlmConfig) -> Unit,
    onTestConnection: (LlmConfig) -> Unit
) {
    val context = LocalContext.current
    var baseUrl by remember(config) { mutableStateOf(config.baseUrl) }
    var apiKey by remember(config) { mutableStateOf(config.apiKey) }
    var model by remember(config) { mutableStateOf(config.model) }
    var asrBaseUrl by remember(config) { mutableStateOf(config.asrBaseUrl) }
    var asrApiKey by remember(config) { mutableStateOf(config.asrApiKey) }
    var asrModel by remember(config) { mutableStateOf(config.asrModel) }
    var ttsEnabled by remember(config) { mutableStateOf(config.ttsEnabled) }
    var autoProbeBaud by remember(config) { mutableStateOf(config.autoProbeBaudRate) }
    var defaultBaud by remember(config) { mutableIntStateOf(config.defaultBaudRate) }
    var extraHint by remember(config) { mutableStateOf(config.extraSystemHint) }
    var showKey by remember { mutableStateOf(false) }
    var showAsrKey by remember { mutableStateOf(false) }

    fun currentDraft() = LlmConfig(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        temperature = config.temperature,
        ttsEnabled = ttsEnabled,
        autoProbeBaudRate = autoProbeBaud,
        defaultBaudRate = defaultBaud,
        extraSystemHint = extraHint,
        asrBaseUrl = asrBaseUrl,
        asrApiKey = asrApiKey,
        asrModel = asrModel
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NocColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "AI 模型、语音与串口设置",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = NocColors.TextPrimary
        )

        // DeepSeek API Card
        Card(
            colors = CardDefaults.cardColors(containerColor = NocColors.Surface),
            border = BorderStroke(1.dp, NocColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "DeepSeek 模型配置（走手机 4G/5G 流量）",
                    color = NocColors.Cyan,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )

                Text("选择 DeepSeek 模型：", fontSize = 11.sp, color = NocColors.TextMuted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LlmConfig.PRESETS.forEach { preset ->
                        FilterChip(
                            selected = model == preset.defaultModel,
                            onClick = {
                                baseUrl = preset.baseUrl
                                model = preset.defaultModel
                            },
                            label = { Text(preset.name, fontSize = 11.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("DeepSeek Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        androidx.compose.material3.TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "隐藏" else "显示", fontSize = 11.sp)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("模型名称 (Model)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = extraHint,
                    onValueChange = { extraHint = it },
                    label = { Text("附加运维规范提示词（可选）") },
                    placeholder = { Text("例如：所有接入端口默认开启 bpdu-protection", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth()
                )

                if (!testStatus.isNullOrBlank()) {
                    Text(
                        text = testStatus,
                        fontSize = 12.sp,
                        color = if (testStatus.startsWith("✅")) NocColors.Emerald else NocColors.Amber
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onTestConnection(currentDraft()) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("测试连通性")
                    }
                    Button(
                        onClick = { onSave(currentDraft()) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("保存设置")
                    }
                }
            }
        }

        // Cloud ASR Card (Solves Xiaomi HyperOS system speech error code 2!)
        Card(
            colors = CardDefaults.cardColors(containerColor = NocColors.Surface),
            border = BorderStroke(1.dp, NocColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "微信式按住说话 · 云端语音转文字（强烈推荐小米 15 开启）",
                    color = NocColors.Purple,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = "国行小米 HyperOS 内置系统语音常报 code=2。配置硅基流动（siliconflow.cn 免费 SenseVoiceSmall）后，按住说话实时波形录音并秒转中文，彻底不报错！",
                    color = NocColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LlmConfig.ASR_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = asrModel == preset.defaultModel,
                            onClick = {
                                asrBaseUrl = preset.baseUrl
                                asrModel = preset.defaultModel
                            },
                            label = { Text(preset.name, fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = asrBaseUrl,
                    onValueChange = { asrBaseUrl = it },
                    label = { Text("语音接口 Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = asrApiKey,
                    onValueChange = { asrApiKey = it },
                    label = { Text("语音 API Key（留空则尝试本机系统语音）") },
                    singleLine = true,
                    visualTransformation = if (showAsrKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        androidx.compose.material3.TextButton(onClick = { showAsrKey = !showAsrKey }) {
                            Text(if (showAsrKey) "隐藏" else "显示", fontSize = 11.sp)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = asrModel,
                    onValueChange = { asrModel = it },
                    label = { Text("语音模型名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onSave(currentDraft()) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("保存语音识别设置")
                }
            }
        }

        // Serial & Voice Card
        Card(
            colors = CardDefaults.cardColors(containerColor = NocColors.Surface),
            border = BorderStroke(1.dp, NocColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "串口与系统语音设置",
                    color = NocColors.Emerald,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )

                Text("默认波特率 (8N1)：", fontSize = 12.sp, color = NocColors.TextSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SerialConfig.COMMON_BAUD_RATES.forEach { baud ->
                        FilterChip(
                            selected = defaultBaud == baud,
                            onClick = { defaultBaud = baud },
                            label = { Text("$baud", fontSize = 11.sp) }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动探测波特率 (9600 / 115200)", color = NocColors.TextPrimary, fontSize = 13.sp)
                        Text("若默认波特率乱码或无响应，自动试探另一常用速率", color = NocColors.TextMuted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = autoProbeBaud, onCheckedChange = { autoProbeBaud = it })
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用系统 TTS 语音播报", color = NocColors.TextPrimary, fontSize = 13.sp)
                        Text("播报只读查询摘要、高危告警与配置执行核验结果", color = NocColors.TextMuted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = ttsEnabled, onCheckedChange = { ttsEnabled = it })
                }

                Button(
                    onClick = { onSave(currentDraft()) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("应用串口与语音设置")
                }
            }
        }

        // Phone OEM & Android 15 Compatibility Diagnostic Card
        if (compatReport != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = NocColors.Surface),
                border = BorderStroke(1.dp, NocColors.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "本机适配自检（${compatReport.oem.displayName}）",
                        color = NocColors.Amber,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    val romLabel = if (compatReport.romVersion.isNotBlank()) " · ${compatReport.romVersion}" else ""
                    Text(
                        text = "当前设备：${compatReport.manufacturer} ${compatReport.model}$romLabel · Android ${compatReport.androidVersion} (API ${compatReport.sdkInt})",
                        color = NocColors.TextPrimary,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "USB OTG Host：${if (compatReport.supportsUsbHost) "✅ 支持" else "⚠️ 系统未声明（请检查 OTG 开关）"}  |  系统语音引擎：${if (compatReport.inlineSpeechAvailable || compatReport.speechServicesCount > 0) "✅ 可用" else "⚠️ 走弹窗/输入法语音兜底"}",
                        color = NocColors.TextSecondary,
                        fontSize = 11.sp
                    )
                    compatReport.oemTips.forEach { tip ->
                        Text(
                            text = "• $tip",
                            color = NocColors.TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { DeviceCompatHelper.openAppDetailsSettings(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("应用省电/权限", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { DeviceCompatHelper.openSystemSettings(context) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("系统设置 (OTG)", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}
