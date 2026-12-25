package com.buffer40s

import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

class VoiceManager(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onCommandStart: () -> Unit,
    private val onCommandStop: () -> Unit
) : RecognitionListener {

    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var active = false
    private var isRecordingLong = false

    fun setPausedForVideo(paused: Boolean) {
        isRecordingLong = paused
    }

    fun start() {
        if (active) return
        active = true
        onStatus("⏳ Carregando voz offline...")

        StorageService.unpack(
            context,
            "model-pt",
            "model",
            { unpackedModel ->
                if (!active) {
                    unpackedModel.close()
                    return@unpack
                }
                model = unpackedModel
                iniciarEscuta()
            },
            { exception ->
                onStatus("⚠️ Erro modelo voz: ${exception.message}")
            }
        )
    }

    private fun iniciarEscuta() {
        val m = model ?: return
        try {
            val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)
            val cmdIniciar = prefs.getString("comando", "salvar")?.trim()?.lowercase() ?: "salvar"
            val cmdParar = prefs.getString("comando_parar", "parar")?.trim()?.lowercase() ?: "parar"

            val palavras = linkedSetOf("salvar", "salva", "gravar", "parar", "para", "parou", "[unk]")
            if (cmdIniciar.isNotEmpty()) palavras.add(cmdIniciar)
            if (cmdParar.isNotEmpty()) palavras.add(cmdParar)

            val gramatica = palavras.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
            val recognizer = Recognizer(m, 16000.0f, gramatica)

            speechService = SpeechService(recognizer, 16000.0f).apply {
                startListening(this@VoiceManager)
            }
            onStatus("🎤 Voz offline pronta | Fale ${cmdIniciar.uppercase()}")
        } catch (e: Exception) {
            onStatus("⚠️ Falha voz: ${e.message}")
        }
    }

    fun stop() {
        active = false
        try {
            speechService?.stop()
            speechService?.shutdown()
        } catch (_: Exception) {}
        speechService = null

        try {
            model?.close()
        } catch (_: Exception) {}
        model = null
    }

    override fun onPartialResult(hypothesis: String?) {
        processarTexto(hypothesis, "partial")
    }

    override fun onResult(hypothesis: String?) {
        processarTexto(hypothesis, "text")
    }

    override fun onFinalResult(hypothesis: String?) {
        processarTexto(hypothesis, "text")
    }

    private fun processarTexto(jsonStr: String?, chave: String) {
        if (!active || jsonStr.isNullOrBlank()) return
        try {
            val texto = JSONObject(jsonStr).optString(chave, "").lowercase()
            if (texto.isBlank()) return

            val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)
            val cmdIniciar = prefs.getString("comando", "salvar")?.trim()?.lowercase() ?: "salvar"
            val cmdParar = prefs.getString("comando_parar", "parar")?.trim()?.lowercase() ?: "parar"

            if (!isRecordingLong && (texto.contains(cmdIniciar) || texto.contains("salva") || texto.contains("gravar"))) {
                onCommandStart()
            } else if (isRecordingLong && (texto.contains(cmdParar) || texto.contains("para") || texto.contains("parou"))) {
                onCommandStop()
            }
        } catch (_: Exception) {}
    }

    override fun onError(exception: Exception?) {
        if (active) {
            onStatus("⚠️ Erro voz: ${exception?.message}")
        }
    }

    override fun onTimeout() {
        if (active) {
            speechService?.startListening(this)
        }
    }
}
