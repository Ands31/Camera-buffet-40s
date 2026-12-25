package com.buffer40s

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.*
import android.net.Uri
import android.os.*
import android.speech.*
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.nio.ByteBuffer
import java.util.*

class MainActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var btnRecord: FrameLayout
    private lateinit var recordInner: View
    private lateinit var btnFlash: TextView

    private var camera: Camera? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    private var front = false
    private var flashOn = false
    private val chunks = ArrayDeque<File>()
    private val handler = Handler(Looper.getMainLooper())

    private var running = false
    private var isCapturingLong = false
    private var currentRecordingFile: File? = null
    private var geracao = 0
    private var ultimoComando = 0L

    private fun prefs() = getSharedPreferences("config", MODE_PRIVATE)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        front = prefs().getBoolean("frontal", false)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))

        // Barra superior: Flash | Status | Configurações
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(12))
        }

        btnFlash = TextView(this).apply {
            text = "⚡ OFF"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0x66000000)
                cornerRadius = dp(20).toFloat()
            }
            setOnClickListener { toggleFlash() }
        }

        status = TextView(this).apply {
            text = "Iniciando..."
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0x66000000)
                cornerRadius = dp(20).toFloat()
            }
        }

        val btnConfig = TextView(this).apply {
            text = "⚙"
            setTextColor(Color.WHITE)
            textSize = 22f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(0x66000000)
                cornerRadius = dp(20).toFloat()
            }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        }

        topBar.addView(btnFlash)
        topBar.addView(status, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(8); marginEnd = dp(8)
        })
        topBar.addView(btnConfig)
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Barra inferior: Botão circular vermelho + Botão circular transparente
        val bottomBar = FrameLayout(this).apply {
            setPadding(dp(24), dp(16), dp(24), dp(36))
        }

        // Botão central: Círculo vermelho sem escrita
        btnRecord = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(4), Color.WHITE)
            }
            setOnClickListener {
                if (isCapturingLong) stopAndSaveRecording() else startLongRecording()
            }
        }
        recordInner = View(this)
        btnRecord.addView(recordInner, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER))
        updateRecordButtonUI()

        // Botão lateral: Círculo transparente com borda branca para trocar câmera
        val btnFlip = TextView(this).apply {
            text = "↻"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x22FFFFFF)
                setStroke(dp(2), Color.WHITE)
            }
            setOnClickListener {
                if (isCapturingLong) {
                    Toast.makeText(this@MainActivity, "Pare a gravação antes de trocar a câmera", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                front = !front
                flashOn = false
                updateFlashUI()
                prefs().edit().putBoolean("frontal", front).apply()
                startCamera()
            }
        }

        bottomBar.addView(btnRecord, FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER))
        bottomBar.addView(btnFlip, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(root)

        val perms = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        if (perms.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
            ActivityCompat.requestPermissions(this, perms, 1)
        } else {
            startAll()
        }
    }

    private fun updateRecordButtonUI() {
        recordInner.background = GradientDrawable().apply {
            if (isCapturingLong) {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.RED)
            } else {
                shape = GradientDrawable.OVAL
                setColor(Color.RED)
            }
        }
        val lp = recordInner.layoutParams as FrameLayout.LayoutParams
        val size = if (isCapturingLong) dp(32) else dp(58)
        lp.width = size
        lp.height = size
        recordInner.layoutParams = lp
    }

    private fun toggleFlash() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit() || front) {
            Toast.makeText(this, "Flash indisponível nesta câmera", Toast.LENGTH_SHORT).show()
            return
        }
        flashOn = !flashOn
        cam.cameraControl.enableTorch(flashOn)
        updateFlashUI()
    }

    private fun updateFlashUI() {
        btnFlash.text = if (flashOn) "⚡ ON" else "⚡ OFF"
        (btnFlash.background as? GradientDrawable)?.setColor(if (flashOn) 0xAAFFA000.toInt() else 0x66000000)
    }

    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) {
        super.onRequestPermissionsResult(r, p, g)
        startAll()
    }

    override fun onResume() {
        super.onResume()
        val novaFront = prefs().getBoolean("frontal", front)
        if (novaFront != front) {
            front = novaFront
            if (running && !isCapturingLong) startCamera()
        }
    }

    private fun startAll() {
        try { startForegroundService(Intent(this, BufferService::class.java)) } catch (_: Exception) {}
        startCamera()
        startVoice()
    }

    private fun getSelectedQuality(): Quality {
        return when (prefs().getString("qualidade", "720p")) {
            "480p" -> Quality.SD
            "1080p" -> Quality.FHD
            else -> Quality.HD
        }
    }

    private fun getBufferSeconds(): Int {
        return prefs().getInt("buffer_segundos", 40)
    }

    private fun startCamera() {
        val minhaGeracao = ++geracao
        running = false
        isCapturingLong = false
        updateRecordButtonUI()
        handler.removeCallbacksAndMessages(null)
        try { recording?.stop() } catch (_: Exception) {}
        recording = null
        chunks.forEach { it.delete() }
        chunks.clear()
        status.text = "Preparando câmera..."

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (minhaGeracao != geracao) return@addListener
            val provider = future.get()
            val prev = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(getSelectedQuality(), FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)
            val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, prev, videoCapture)
                if (flashOn && camera?.cameraInfo?.hasFlashUnit() == true) {
                    camera?.cameraControl?.enableTorch(true)
                }
                val bufSec = getBufferSeconds()
                status.text = "Buffer ${bufSec}s ativo"
                running = true
