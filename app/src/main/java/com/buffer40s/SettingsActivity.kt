package com.buffer40s

import android.content.Intent
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts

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
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        val comando = EditText(this).apply {
            hint = "Comando de voz (ex: salvar)"
            setText(prefs.getString("comando", "salvar"))
        }
        val camera = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Câmera traseira", "Câmera frontal"))
            setSelection(if (prefs.getBoolean("frontal", false)) 1 else 0)
        }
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
        val pastaAtual = TextView(this).apply {
            text = "Pasta: ${prefs.getString("pasta", "Padrão do app")}"
        }
        val btnPasta = Button(this).apply {
            text = "Escolher pasta de destino"
            setOnClickListener { escolherPasta.launch(null) }
        }
        val btnSalvar = Button(this).apply {
            text = "Salvar"
            setOnClickListener {
                prefs.edit()
                    .putString("comando", comando.text.toString().trim().lowercase())
                    .putBoolean("frontal", camera.selectedItemPosition == 1)
                    .putInt("sensibilidade", sensibilidade.progress)
                    .apply()
                Toast.makeText(this@SettingsActivity, "Salvo! Feche e abra o app", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        layout.addView(TextView(this).apply { text = "Comando de voz" })
        layout.addView(comando)
        layout.addView(TextView(this).apply { text = "Câmera" })
        layout.addView(camera)
        layout.addView(labelSens)
        layout.addView(sensibilidade)
        layout.addView(pastaAtual)
        layout.addView(btnPasta)
        layout.addView(btnSalvar)
        setContentView(layout)
    }
}
