package com.buffer40s

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

class VoiceManager(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onCommandStart: () -> Unit,
    private val onCommandStop: () -> Unit
) {
    @Volatile private var active = false
    @Volatile private var isPausedForVideo = false
    private var workerThread: Thread? = null

    fun setPausedForVideo(paused: Boolean) {
        isPausedForVideo = paused
    }

    fun start() {
        if (active) return
        active = true
        isPausedForVideo = false
        workerThread = Thread { listenLoop() }.apply { start() }
    }

    fun stop() {
        active = false
        workerThread?.interrupt()
        workerThread = null
    }

    @SuppressLint("MissingPermission")
    private fun listenLoop() {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onStatus("⚠️ Microfone indisponível")
            return
        }

        val buffer = ShortArray(minBuf / 2)
        var recorder: AudioRecord? = null

        while (active) {
            if (isPausedForVideo) {
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Exception) {}
                recorder = null
                try { Thread.sleep(200) } catch (_: InterruptedException) { break }
                continue
            }

            try {
                if (recorder == null) {
                    recorder = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                        recorder.release()
                        recorder = null
                        Thread.sleep(500)
                        continue
                    }
                    recorder.startRecording()
                }

                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0 && !isPausedForVideo) {
                    var sum = 0.0
                    for (i in 0 until read) {
                        val s = buffer[i].toDouble()
                        sum += s * s
                    }
                    val rms = sqrt(sum / read)

                    // Sensibilidade: 100% = dispara mais fácil (limiar 1800), 0% = exige voz bem alta (limiar 9500)
                    val sens = context.getSharedPreferences("config", Context.MODE_PRIVATE)
                        .getInt("sensibilidade", 50)
                    val threshold = 9500.0 - (sens * 77.0)

                    if (rms > threshold) {
                        onCommandStart()
                        Thread.sleep(1500)
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                try { recorder?.release() } catch (_: Exception) {}
                recorder = null
                try { Thread.sleep(500) } catch (_: InterruptedException) { break }
            }
        }

        try {
            recorder?.stop()
            recorder?.release()
        } catch (_: Exception) {}
    }
}
