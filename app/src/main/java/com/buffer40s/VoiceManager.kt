package com.buffer40s

import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
    private var active = false
    private var isPausedForVideo = false

    fun setPausedForVideo(paused: Boolean) {
        isPausedForVideo = paused
        if (paused) {
            handler.removeCallbacksAndMessages(null)
            destroyRecognizer()
        } else if (active) {
            scheduleRestart(400L)
        }
    }

    fun start() {
        active = true
        isPausedForVideo = false
        handler.post { initAndListen() }
    }

    fun stop() {
        active = false
        handler.removeCallbacksAndMessages(null)
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
    }

    private fun createGoogleRecognizer(): SpeechRecognizer {
        val googleService = ComponentName(
            "com.google.android.googlequicksearchbox",
            "com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
        )
        return try {
            SpeechRecognizer.createSpeechRecognizer(context, googleService)
        } catch (_: Exception) {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
    }

    private fun initAndListen() {
        if (!active || isPausedForVideo) return

        try {
            destroyRecognizer()
            val sr = createGoogleRecognizer()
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
                override fun onReadyForSpeech(p: Bundle?) {}

                override fun onResults(b: Bundle?) {
                    checkWords(b)
                    scheduleRestart(200L)
                }

                override fun onPartialResults(b: Bundle?) {
                    checkWords(b)
                }

                override fun onError(error: Int) {
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        onStatus("⚠️ Mic cód $error | Fale SALVAR")
                    }
                    scheduleRestart(if (error == 11) 1500L else 500L)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            sr.startListening(intent)
        } catch (e: Exception) {
            onStatus("⚠️ Erro voz: ${e.message}")
            scheduleRestart(1000L)
        }
    }

    private fun checkWords(b: Bundle?) {
        val lista = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        val texto = lista.joinToString(" ").lowercase()
        val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)
        val cmdIniciar = prefs.getString("comando", "salvar")?.lowercase() ?: "salvar"
        val cmdParar = prefs.getString("comando_parar", "parar")?.lowercase() ?: "parar"

        if (!isPausedForVideo && (texto.contains(cmdIniciar) || texto.contains("salva") || texto.contains("gravar"))) {
            onCommandStart()
        } else if (isPausedForVideo && (texto.contains(cmdParar) || texto.contains("para") || texto.contains("parou"))) {
            onCommandStop()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        handler.removeCallbacksAndMessages(null)
        if (active && !isPausedForVideo) {
            handler.postDelayed({ initAndListen() }, delayMs)
        }
    }
}
