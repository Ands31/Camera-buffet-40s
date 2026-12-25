package com.buffer40s

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {

    private val escolherPasta = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            getSharedPreferences("config", MODE_PRIVATE).edit()
                .putString("pasta", uri.toString()).apply()
            Toast.makeText(this, "Pasta salva", Toast.LENGTH_SHORT).show()
            recreate()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("config", MODE_PRIVATE)

        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        // Botão de Tutorial Rápido no topo
        val btnTutorial = Button(this).apply {
            text = "📖 Como usar o app (Tutorial)"
            setOnClickListener { mostrarTutorial() }
        }

        // 1. Tempo de Buffer (10s, 25s, 40s)
        val opcoesBuffer = listOf("10 segundos", "25 segundos", "40 segundos")
        val valoresBuffer = listOf(10, 25, 40)
        val bufferAtual = prefs.getInt("buffer_segundos", 40)
        val spinnerBuffer = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                opcoesBuffer
            )
            val idx = valoresBuffer.indexOf(bufferAtual)
            setSelection(if (idx >= 0) idx else 2)
        }

        // 2. Qualidade da imagem (480p, 720p, 1080p)
        val opcoesQualidade = listOf("480p (SD - Leve)", "720p (HD - Padrão)", "1080p (Full HD)")
        val valoresQualidade = listOf("480p", "720p", "1080p")
        val qualidadeAtual = prefs.getString("qualidade", "720p")
        val spinnerQualidade = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                opcoesQualidade
            )
            val idx = valoresQualidade.indexOf(qualidadeAtual)
            setSelection(if (idx >= 0) idx else 1)
        }

        // 3. Comandos de voz (Iniciar e Parar)
        val comandoIniciar = EditText(this).apply {
            hint = "Comando para iniciar (ex: salvar)"
            setText(prefs.getString("comando", "salvar"))
        }

        val comandoParar = EditText(this).apply {
            hint = "Comando para parar (ex: parar)"
            setText(prefs.getString("comando_parar", "parar"))
        }

        // 4. Câmera padrão
        val camera = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Câmera traseira", "Câmera frontal")
            )
            setSelection(if (prefs.getBoolean("frontal", false)) 1 else 0)
        }
        // 5. Volume do Bip de confirmação
        val volumeBip = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("volume_bip", 80)
        }
        val labelVolumeBip = TextView(this).apply {
            text = "Volume do bip de aviso: ${volumeBip.progress}%"
        }
        volumeBip.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                labelVolumeBip.text = "Volume do bip de aviso: $p%"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        // 6. Sensibilidade
        val sensibilidade = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("sensibilidade", 50)
        }
        val labelSens = TextView(this).apply {
            text = "Sensibilidade ao comando: ${sensibilidade.progress}%"
        }
        sensibilidade.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                labelSens.text = "Sensibilidade ao comando: $p%"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        // 7. Pasta de destino
        val pastaAtual = TextView(this).apply {
            text = "Pasta: ${prefs.getString("pasta", "Padrão do app")}"
            setPadding(0, 16, 0, 8)
        }
        val btnPasta = Button(this).apply {
            text = "Escolher pasta de destino"
            setOnClickListener { escolherPasta.launch(null) }
        }

        // 8. Botão Salvar
        val btnSalvar = Button(this).apply {
            text = "Salvar Configurações"
            setOnClickListener {
                prefs.edit()
                    .putInt("buffer_segundos", valoresBuffer[spinnerBuffer.selectedItemPosition])
                    .putString("qualidade", valoresQualidade[spinnerQualidade.selectedItemPosition])
                    .putString("comando", comandoIniciar.text.toString().trim().lowercase())
                    .putString("comando_parar", comandoParar.text.toString().trim().lowercase())
                    .putBoolean("frontal", camera.selectedItemPosition == 1)
                    .putInt("volume_bip", volumeBip.progress)
                    .putInt("sensibilidade", sensibilidade.progress)
                    .apply()
                Toast.makeText(
                    this@SettingsActivity,
                    "Salvo! Reabra o app para aplicar qualidade e buffer",
                    Toast.LENGTH_LONG
                ).show()
                finish()
            }
        }

        layout.addView(btnTutorial)
        layout.addView(TextView(this).apply { text = "Tempo de Buffer (pré-gravação)" })
        layout.addView(spinnerBuffer)
        layout.addView(TextView(this).apply { text = "Qualidade da Imagem" })
        layout.addView(spinnerQualidade)
        layout.addView(TextView(this).apply { text = "Comando de voz para INICIAR" })
        layout.addView(comandoIniciar)
        layout.addView(TextView(this).apply { text = "Comando de voz para PARAR" })
        layout.addView(comandoParar)
        layout.addView(TextView(this).apply { text = "Câmera padrão" })
        layout.addView(camera)
        layout.addView(labelVolumeBip)
        layout.addView(volumeBip)
        layout.addView(labelSens)
        layout.addView(sensibilidade)
        layout.addView(pastaAtual)
        layout.addView(btnPasta)
        layout.addView(btnSalvar)

        scroll.addView(layout)
        setContentView(scroll)
    }

    private fun mostrarTutorial() {
        val texto = """
            1. COMO FUNCIONA O BUFFER
            O app mantém os últimos segundos (até 40s) sempre prontos na memória temporária, apagando os antigos automaticamente sem lotar seu celular.

            2. GRAVANDO A FISGADA
            • Por voz: Fale "SALVAR" (ou sua palavra configurada). Você ouvirá um bip e o vídeo incluirá os 40s anteriores + o que acontecer dali em diante.
            • Para encerrar: Fale "PARAR" ou toque no quadrado vermelho.

            3. ECONOMIA DE BATERIA (🌙)
            Toque no botão 🌙 no topo para escurecer a tela. A câmera e o microfone continuam ativos! Dê um DUPLO TOQUE na tela preta para voltar.

            4. FECHAR COMPLETAMENTE (✕)
            Toque no botão ✕ vermelho no topo para desligar câmera, microfone e encerrar o app sem gastar bateria em segundo plano.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Tutorial - Câmera do Pescador")
            .setMessage(texto)
            .setPositiveButton("Entendi", null)
            .show()
    }
}
                    status.text = "Erro ao salvar: ${e.message}"
                    if (running) startNextSegment(geracao)
                }
            }
        }.start()
    }

    private fun startVoice() {
        voiceManager?.stop()
        voiceManager = VoiceManager(
            context = this,
            onStatus = { msg -> runOnUiThread { status.text = msg } },
            onCommandStart = { runOnUiThread { startLongRecording() } },
            onCommandStop = { runOnUiThread { stopAndSaveRecording() } }
        )
        voiceManager?.start()
    }
}
