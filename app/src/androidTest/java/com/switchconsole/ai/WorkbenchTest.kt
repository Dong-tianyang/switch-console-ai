package com.switchconsole.ai

import android.content.ClipDescription
import android.content.Context
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.switchconsole.ai.voice.OfflineSpeech
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkbenchTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun waitFor(matcher: SemanticsMatcher, timeout: Long = 15_000) {
        try {
            ui.waitUntil(timeout) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        } catch (error: ComposeTimeoutException) {
            throw AssertionError("Waiting for ${matcher.description}\n${ui.onRoot().printToString()}", error)
        }
    }

    private fun connect(model: String, prompt: String) {
        ui.onNodeWithText("连接交换机").performClick()
        ui.onNodeWithText("模拟交换机").performClick()
        ui.onNodeWithTag("connect-$model").performScrollTo().performClick()
        waitFor(hasText(prompt, substring = true))
        waitFor(hasContentDescription("发送 CLI") and isEnabled())
    }

    @Test fun splitLayoutCliAndAssistant() {
        ui.runOnIdle {
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, ui.activity.resources.configuration.orientation)
        }
        connect("HUAWEI_VRP", "<HUAWEI")
        ui.onNodeWithText("全屏终端").performClick()
        ui.onNodeWithTag("assistant-input").assertDoesNotExist()
        ui.onNodeWithText("显示侧栏").performClick()
        ui.onNodeWithTag("assistant-input").assertExists()
        ui.onNodeWithText("换行", substring = false).performClick()
        ui.onNodeWithText("已换行").assertExists()
        ui.onNodeWithText("A+").performClick()
        ui.onNodeWithText("A−").performClick()

        val terminal = ui.onNodeWithTag("terminal-input")
        terminal.performClick()
        ui.waitUntil(5000) {
            ui.runOnUiThread {
                ViewCompat.getRootWindowInsets(ui.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            }
        }
        terminal.performTextInput("display version")
        terminal.assertTextContains("display version")
        ui.onNodeWithContentDescription("发送 CLI").performClick()
        waitFor(hasText("CPU utilization: 8%", substring = true))
        ui.onNodeWithText("记录", substring = false).performClick()
        waitFor(hasText("> display version", substring = false))
        ui.onNodeWithText("助手", substring = false).performClick()
        ui.onNodeWithContentDescription("常用命令和历史").performClick()
        ui.onNodeWithText("display version", substring = false).performClick()
        ui.onNodeWithTag("terminal-input").assertTextContains("display version")
        ui.onNodeWithContentDescription("复制终端").performClick()
        ui.runOnIdle {
            val clipboard = ui.activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            assertTrue(clipboard.primaryClipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true)
        }

        ui.onNodeWithTag("assistant-input").performTextInput("查看 Console 口认证方式")
        ui.onNodeWithText("发送", substring = false).performClick()
        waitFor(hasText("当前认证方式为 password", substring = true))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        File(instrumentation.targetContext.filesDir, "workbench-preview.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun portSurveyAndRecords() {
        connect("HUAWEI_VRP", "<HUAWEI")
        ui.onNodeWithText("端口", substring = false).performClick()
        ui.onNodeWithText("读端口").performClick()
        waitFor(hasText("3 个端口", substring = true))
        ui.onNodeWithText("GE0/0/1", substring = false).performClick()
        waitFor(hasText("Optical/Transceiver:", substring = true))
        waitFor(hasText("巡检") and isEnabled())
        ui.onNodeWithText("巡检").performClick()
        ui.waitUntil(20_000) {
            ui.onAllNodes(hasText("导出") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("导出").performClick()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val cache = File(instrumentation.targetContext.cacheDir, "exports")
        val report = cache.listFiles().orEmpty().filter { it.extension == "csv" }.maxByOrNull { it.lastModified() }
        assertNotNull(report)
        assertTrue(report!!.readText().contains("Memory utilization: 34%"))
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        ui.onNodeWithText("记录", substring = false).performClick()
        ui.onNodeWithText("打开完整审计").assertIsDisplayed()
        ui.onNodeWithText("打开完整审计").performClick()
        ui.onNodeWithText("控制台").performClick()
        ui.onNodeWithText("工具").performClick()
        ui.onNodeWithText("设置", substring = false).performClick()
        waitFor(hasText("设置", substring = true))
    }

    @Test fun consoleChangeRequiresConfirmationAndReadsBackState() {
        connect("HUAWEI_VRP", "<HUAWEI")
        val assistant = ui.onNodeWithTag("assistant-input")
        assistant.performTextInput("取消 Console 口登录密码")
        ui.onNodeWithText("发送", substring = false).performClick()
        waitFor(hasText("本地方案", substring = true))
        ui.onNodeWithTag("assistant-thread").performScrollToNode(hasText("核对命令"))
        ui.onNodeWithText("核对命令").performScrollTo().performClick()
        ui.onNodeWithText("确认下发执行").assertIsDisplayed().performClick()
        waitFor(hasText("Console 0 认证模式 none", substring = true), 25_000)
        assistant.performTextInput("查看 Console 口认证方式")
        ui.onNodeWithText("发送", substring = false).performClick()
        waitFor(hasText("当前认证方式为 none", substring = true))
    }

    @Test fun simulatedH3cAndZteReconnect() {
        connect("H3C_COMWARE", "<H3C")
        ui.onNodeWithText("断开", substring = false).performClick()
        waitFor(hasText("连接交换机"))
        connect("ZTE_V3", "ZXR10-5950#")
        ui.onNodeWithText("端口", substring = false).performClick()
        ui.onNodeWithText("读端口").performClick()
        waitFor(hasText("3 个端口", substring = true))
    }

    @Test fun terminalShortcutsInspectStepBackAndSaveLocalFile() {
        connect("HUAWEI_VRP", "<HUAWEI")
        ui.onNodeWithText("查看串口认证").assertDoesNotExist()
        ui.onNodeWithText("取消串口密码").assertDoesNotExist()
        ui.onNodeWithText("返回上一级").assertIsNotEnabled()
        ui.onNodeWithText("查看当前配置").performClick()
        waitFor(hasText("port trunk allow-pass vlan", substring = true))
        waitFor(hasText("查看当前配置") and isEnabled())

        val terminal = ui.onNodeWithTag("terminal-input")
        terminal.performTextInput("system-view")
        terminal.performImeAction()
        waitFor(hasText("[HUAWEI-S5735]"))
        terminal.performTextInput("interface GigabitEthernet0/0/1")
        terminal.performImeAction()
        waitFor(hasText("[HUAWEI-S5735-GigabitEthernet0/0/1]"))
        ui.onNodeWithText("返回上一级").performClick()
        waitFor(hasText("[HUAWEI-S5735]"))
        waitFor(hasText("返回上一级") and isEnabled())
        ui.onNodeWithText("返回上一级").performClick()
        waitFor(hasText("返回上一级") and isNotEnabled())
        waitFor(hasText("保存到本机") and isEnabled())

        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.onNodeWithText("保存到本机").performClick()
        var saveButton: AccessibilityNodeInfo? = null
        ui.waitUntil(12_000) {
            saveButton = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("Save")
                ?.firstOrNull { it.text?.toString().equals("Save", true) && it.isClickable && it.isEnabled }
            saveButton != null
        }
        assertTrue(checkNotNull(saveButton).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitFor(hasText("整机配置已保存到本机", substring = false))
    }

    @Test fun bundledMandarinDecoderRunsOnAndroid() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pcm = instrumentation.context.assets.open("mandarin-port-query.pcm").use { it.readBytes() }
        assertEquals("请查看交换机的端口状态", OfflineSpeech.recognize(instrumentation.targetContext, pcm))
    }
}
