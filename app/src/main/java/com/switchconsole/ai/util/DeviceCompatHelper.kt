package com.switchconsole.ai.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

enum class PhoneOem(val displayName: String) {
    XIAOMI("小米 / Redmi (HyperOS / MIUI)"),
    OPPO_REALME_ONEPLUS("OPPO / realme / 一加 (ColorOS)"),
    VIVO_IQOO("vivo / iQOO (OriginOS)"),
    HUAWEI_HONOR("华为 / 荣耀 (HarmonyOS / MagicOS)"),
    SAMSUNG("三星 (One UI)"),
    GENERIC("通用 Android")
}

data class DeviceCompatReport(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val sdkInt: Int,
    val oem: PhoneOem,
    val romVersion: String = "",
    val supportsUsbHost: Boolean,
    val speechServicesCount: Int,
    val inlineSpeechAvailable: Boolean,
    val oemTips: List<String>
)

/**
 * 多品牌 Android 手机兼容性探测与 OEM 适配工具。
 * 重点覆盖：小米 15 (HyperOS 4 / Android 15–16)、OPPO/vivo/realme、华为/荣耀、三星及通用 Android 8–16 机型。
 */
object DeviceCompatHelper {

    fun classifyOem(manufacturer: String, brand: String = ""): PhoneOem {
        val m = "$manufacturer $brand".lowercase()
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> PhoneOem.XIAOMI
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> PhoneOem.OPPO_REALME_ONEPLUS
            m.contains("vivo") || m.contains("iqoo") -> PhoneOem.VIVO_IQOO
            m.contains("huawei") || m.contains("honor") -> PhoneOem.HUAWEI_HONOR
            m.contains("samsung") -> PhoneOem.SAMSUNG
            else -> PhoneOem.GENERIC
        }
    }

    fun buildTipsForOem(oem: PhoneOem, sdkInt: Int): List<String> {
        val tips = mutableListOf<String>()
        when (oem) {
            PhoneOem.XIAOMI -> {
                tips.add("小米 15 / HyperOS 4 机型 Type-C 口默认支持 OTG，直接插 FTDI FT232R Console 线并在系统弹窗点「允许」即可自动连接。")
                tips.add("为避免机房切换微信/查资料时串口断开，建议点击下方「应用省电/权限」→ 省电策略设为「无限制」。")
                tips.add("若国行 HyperOS 提示无系统语音识别服务，App 会自动尝试调起系统语音弹窗，也可直接使用底部「AI文字」+ 语音输入法。")
            }
            PhoneOem.OPPO_REALME_ONEPLUS -> {
                tips.add("OPPO / realme / 一加手机需先在「系统设置 → 其他设置 → OTG 连接」手动打开 OTG 开关（10 分钟无连接会自动关闭）。")
                tips.add("建议在电池设置中允许本应用后台运行，防止机房调试切屏断流。")
            }
            PhoneOem.VIVO_IQOO -> {
                tips.add("vivo / iQOO 手机需在「系统设置 → 蓝牙与设备 → OTG」中手动打开 OTG 开关后再插 Console 线。")
                tips.add("建议在电池管理中将本应用设为「允许高耗电/后台运行」。")
            }
            PhoneOem.HUAWEI_HONOR -> {
                tips.add("华为 / 荣耀手机插入 Console 线后若弹出 USB 连接方式，请保持「仅充电」，切勿切换到传输文件，否则会干扰串口枚举。")
                tips.add("建议在「应用启动管理」关闭自动管理并允许后台活动。")
            }
            PhoneOem.SAMSUNG -> {
                tips.add("三星机型默认支持 USB OTG，直接插 FT232R / CH340 / CP2102 串口线授权即可；建议在电池选项设为「不受限制」。")
            }
            PhoneOem.GENERIC -> {
                tips.add("请确认手机支持 USB OTG（部分机型需在系统设置中手动开启 OTG），插入 FT232R 线并授权 USB 访问即可。")
            }
        }
        if (sdkInt >= 35) {
            tips.add("已启用 Android ${if (sdkInt >= 36) "16" else "15"} (API $sdkInt) 全面屏 Edge-to-Edge 安全区、自适应窗口与 USB 授权广播专项兼容。")
        }
        return tips
    }

    private fun readSystemProperty(key: String): String {
        return runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val get = clazz.getMethod("get", String::class.java, String::class.java)
            (get.invoke(null, key, "") as? String).orEmpty().trim()
        }.getOrDefault("")
    }

    private fun detectRomVersion(oem: PhoneOem): String {
        return when (oem) {
            PhoneOem.XIAOMI -> {
                val hyperOs = readSystemProperty("ro.mi.os.version.name")
                val miui = readSystemProperty("ro.miui.ui.version.name")
                when {
                    hyperOs.isNotBlank() -> "HyperOS ${hyperOs.removePrefix("OS")}"
                    miui.isNotBlank() -> miui
                    else -> "HyperOS"
                }
            }
            PhoneOem.HUAWEI_HONOR -> readSystemProperty("hw_sc.build.platform.version").ifBlank { "HarmonyOS / MagicOS" }
            PhoneOem.OPPO_REALME_ONEPLUS -> readSystemProperty("ro.build.version.oplusrom").ifBlank { "ColorOS" }
            PhoneOem.VIVO_IQOO -> readSystemProperty("ro.vivo.os.version").ifBlank { "OriginOS" }
            else -> ""
        }
    }

    fun inspect(context: Context): DeviceCompatReport {
        val manufacturer = Build.MANUFACTURER ?: "Unknown"
        val brand = Build.BRAND ?: ""
        val model = Build.MODEL ?: "Android"
        val oem = classifyOem(manufacturer, brand)
        val romVersion = detectRomVersion(oem)
        val supportsUsbHost = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)

        val recognitionServices = runCatching {
            context.packageManager.queryIntentServices(
                Intent(RecognitionService.SERVICE_INTERFACE),
                0
            )
        }.getOrDefault(emptyList())

        val inlineAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false)

        return DeviceCompatReport(
            manufacturer = manufacturer,
            model = model,
            androidVersion = Build.VERSION.RELEASE ?: "${Build.VERSION.SDK_INT}",
            sdkInt = Build.VERSION.SDK_INT,
            oem = oem,
            romVersion = romVersion,
            supportsUsbHost = supportsUsbHost,
            speechServicesCount = recognitionServices.size,
            inlineSpeechAvailable = inlineAvailable,
            oemTips = buildTipsForOem(oem, Build.VERSION.SDK_INT)
        )
    }

    fun openAppDetailsSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun openSystemSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
