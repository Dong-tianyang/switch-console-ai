package com.switchconsole.ai.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

/**
 * 微信风格按住说话录音器：
 * 直接基于 Android AudioRecord 采集 16kHz 16-bit 单声道 PCM 并封装为标准 WAV，
 * 实时回调归一化音量振幅 (0f..1f) 与录音时长，彻底摆脱小米/国行系统语音弹窗报错。
 */
class WeChatAudioRecorder(private val cacheDir: File) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val MIN_DURATION_MS = 450L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var audioRecord: AudioRecord? = null
    private var recordJob: Job? = null
    private val pcmStream = ByteArrayOutputStream()
    private var startTimeMs: Long = 0L

    @Volatile
    private var recording = false

    @SuppressLint("MissingPermission")
    fun start(
        onAmplitude: (normalizedLevel: Float, elapsedMs: Long) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stopAndDiscard()
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBuf <= 0) {
            onError("无法初始化麦克风录音缓冲区")
            return false
        }
        val bufSize = maxOf(minBuf * 2, 4096)
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufSize
            )
        }.getOrElse {
            runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    CHANNEL_CONFIG,
                    AUDIO_FORMAT,
                    bufSize
                )
            }.getOrNull()
        }

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            onError("麦克风初始化失败，请确认已授予录音权限")
            return false
        }

        synchronized(pcmStream) { pcmStream.reset() }
        audioRecord = recorder
        startTimeMs = System.currentTimeMillis()
        recording = true

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            stopAndDiscard()
            onError("启动录音失败: ${e.message}")
            return false
        }

        recordJob = scope.launch {
            val shortBuf = ShortArray(1024)
            val byteBuf = ByteArray(shortBuf.size * 2)
            while (isActive && recording) {
                val read = recorder.read(shortBuf, 0, shortBuf.size)
                if (read > 0) {
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = shortBuf[i].toInt()
                        sumSq += s * s
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                    }
                    synchronized(pcmStream) {
                        pcmStream.write(byteBuf, 0, read * 2)
                    }
                    val rms = sqrt(sumSq / read)
                    // Map RMS (roughly 150..12000 for speech) smoothly to 0f..1f
                    val normalized = ((rms - 120.0) / 5500.0).toFloat().coerceIn(0.05f, 1.0f)
                    onAmplitude(normalized, System.currentTimeMillis() - startTimeMs)
                }
            }
        }
        return true
    }

    /**
     * 结束录音并生成 WAV 文件；若录音时长过短 (<450ms) 返回 failure("说话时间太短")。
     */
    fun stopAndSaveWav(): Result<File> {
        val elapsed = System.currentTimeMillis() - startTimeMs
        recording = false
        recordJob?.cancel()
        recordJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null

        val pcmBytes = synchronized(pcmStream) { pcmStream.toByteArray() }
        if (elapsed < MIN_DURATION_MS || pcmBytes.size < 3200) {
            return Result.failure(IllegalStateException("说话时间太短"))
        }

        return runCatching {
            val outFile = File(cacheDir, "ptt_${System.currentTimeMillis()}.wav")
            FileOutputStream(outFile).use { fos ->
                fos.write(buildWavHeader(pcmBytes.size))
                fos.write(pcmBytes)
            }
            outFile
        }
    }

    fun stopAndDiscard() {
        recording = false
        recordJob?.cancel()
        recordJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        synchronized(pcmStream) { pcmStream.reset() }
    }

    private fun buildWavHeader(pcmDataLength: Int): ByteArray {
        val totalDataLen = pcmDataLength + 36
        val byteRate = SAMPLE_RATE * 2
        val header = ByteArray(44)
        // RIFF
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalDataLen)
        // WAVE
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        // fmt
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16) // PCM chunk size
        writeShortLE(header, 20, 1) // AudioFormat = PCM
        writeShortLE(header, 22, 1) // Mono
        writeIntLE(header, 24, SAMPLE_RATE)
        writeIntLE(header, 28, byteRate)
        writeShortLE(header, 32, 2) // BlockAlign
        writeShortLE(header, 34, 16) // BitsPerSample
        // data
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, pcmDataLength)
        return header
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
