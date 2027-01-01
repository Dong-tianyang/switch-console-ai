package com.switchconsole.ai

import com.switchconsole.ai.voice.MODEL_NAME
import com.switchconsole.ai.voice.transcriptOf
import com.switchconsole.ai.voice.unpackModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineSpeechTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun joinAllSegmentsWithoutChangingPortNumbers() {
        assertEquals("查看端口 24 VLAN 100", transcriptOf(listOf(
            """{"text":"查看 端"}""", """{"text":"口 24 VLAN 100"}""", """{"text":""}"""
        )))
    }

    @Test fun silenceProducesNoDraft() {
        assertThrows(IllegalStateException::class.java) { transcriptOf(listOf("""{"text":" "}""")) }
    }

    @Test fun bundledModelUnpacks() {
        unpackModel(temp.root, File("src/main/assets/$MODEL_NAME.zip").inputStream())
        for (path in listOf("conf/model.conf", "am/final.mdl", "graph/Gr.fst", "graph/HCLr.fst", "ivector/final.ie")) {
            assertTrue(path, File(temp.root, "$MODEL_NAME/$path").length() > 0)
        }
    }

    @Test fun badArchiveLeavesNoInstalledModel() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use {
            it.putNextEntry(ZipEntry("$MODEL_NAME/../escaped"))
            it.write(42)
        }
        assertThrows(IllegalArgumentException::class.java) {
            unpackModel(temp.root, bytes.toByteArray().inputStream())
        }
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }
}
