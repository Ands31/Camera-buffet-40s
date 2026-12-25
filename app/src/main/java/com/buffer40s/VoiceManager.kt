package com.buffer40s

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class VoiceManager(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onCommandStart: () -> Unit,
    private val onCommandStop: () -> Unit
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var active = false
    private var isRecordingLong = false

    fun setRecordingState(recording: Boolean) {
        isRecordingLong = recording
    }

    fun start() {
        active = true
        handler.post { initAndListen() }
    }

    fun stop() {
        active = false
        handler.removeCallbacksAndMessages(null)
        destroyRecognizer()
        unmuteSystemBeep()
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
    }

    private fun muteSystemBeep() {
        try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
            audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) {}
    }

    private fun unmuteSystemBeep() {
        try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
            audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
        } catch (_: Exception) {}
    }

    private fun initAndListen() {
        if (!active) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStatus("❌ Voz indisponível neste celular")
            return
        }

        try {
            muteSystemBeep()
            destroyRecognizer()

            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = sr

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {
                    handler.postDelayed({ unmuteSystemBeep() }, 250L)
                }

                override fun onResults(b: Bundle?) {
                    checkWords(b)
                    scheduleRestart(250L)
                }

                override fun onPartialResults(b: Bundle?) {
                    checkWords(b)
                }

                override fun onError(error: Int) {
                    unmuteSystemBeep()
                    if (error == 11) {
                        destroyRecognizer()
                        scheduleRestart(1500L)
                        return
                    }
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        onStatus("⚠️ Mic erro $error (Fale SALVAR)")
                    }
                    scheduleRestart(600L)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            sr.startListening(intent)
        } catch (e: Exception) {
            unmuteSystemBeep()
            onStatus("⚠️ Falha voz: ${e.message}")
            scheduleRestart(1200L)
        }
    }

    private fun checkWords(b: Bundle?) {
        val lista = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        val texto = lista.joinToString(" ").lowercase()
        val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)
        val cmdIniciar = prefs.getString("comando", "salvar")?.lowercase() ?: "salvar"
        val cmdParar = prefs.getString("comando_parar", "parar")?.lowercase() ?: "parar"

        if (!isRecordingLong && (texto.contains(cmdIniciar) || texto.contains("salva") || texto.contains("gravar"))) {
            onCommandStart()
        } else if (isRecordingLong && (texto.contains(cmdParar) || texto.contains("para") || texto.contains("parou"))) {
            onCommandStop()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        handler.removeCallbacksAndMessages(null)
        if (active) {
            handler.postDelayed({ initAndListen() }, delayMs)
        }
    }
}
