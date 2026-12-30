package com.switchconsole.ai

import com.switchconsole.ai.util.DeviceCompatHelper
import com.switchconsole.ai.util.PhoneOem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCompatTest {

    @Test
    fun classifiesMajorPhoneOemsIncludingXiaomi15() {
        assertEquals(PhoneOem.XIAOMI, DeviceCompatHelper.classifyOem("Xiaomi", "Xiaomi"))
        assertEquals(PhoneOem.XIAOMI, DeviceCompatHelper.classifyOem("Xiaomi", "Redmi"))
        assertEquals(PhoneOem.OPPO_REALME_ONEPLUS, DeviceCompatHelper.classifyOem("OPPO", "OPPO"))
        assertEquals(PhoneOem.OPPO_REALME_ONEPLUS, DeviceCompatHelper.classifyOem("OnePlus", "OnePlus"))
        assertEquals(PhoneOem.OPPO_REALME_ONEPLUS, DeviceCompatHelper.classifyOem("realme", "realme"))
        assertEquals(PhoneOem.VIVO_IQOO, DeviceCompatHelper.classifyOem("vivo", "vivo"))
        assertEquals(PhoneOem.HUAWEI_HONOR, DeviceCompatHelper.classifyOem("HUAWEI", "HUAWEI"))
        assertEquals(PhoneOem.HUAWEI_HONOR, DeviceCompatHelper.classifyOem("HONOR", "HONOR"))
        assertEquals(PhoneOem.SAMSUNG, DeviceCompatHelper.classifyOem("samsung", "samsung"))
        assertEquals(PhoneOem.GENERIC, DeviceCompatHelper.classifyOem("Google", "google"))
    }

    @Test
    fun generatesAndroid15And16OemSpecificTips() {
        val xiaomi15Tips = DeviceCompatHelper.buildTipsForOem(PhoneOem.XIAOMI, sdkInt = 36)
        assertTrue(xiaomi15Tips.any { it.contains("HyperOS 4") && it.contains("FT232R") })
        assertTrue(xiaomi15Tips.any { it.contains("Android 16") })

        val oppoTips = DeviceCompatHelper.buildTipsForOem(PhoneOem.OPPO_REALME_ONEPLUS, sdkInt = 35)
        assertTrue(oppoTips.any { it.contains("OTG") })
        assertTrue(oppoTips.any { it.contains("Android 15") })

        val huaweiTips = DeviceCompatHelper.buildTipsForOem(PhoneOem.HUAWEI_HONOR, sdkInt = 31)
        assertTrue(huaweiTips.any { it.contains("仅充电") })
    }
}
