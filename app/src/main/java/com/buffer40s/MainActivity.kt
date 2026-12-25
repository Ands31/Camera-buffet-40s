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

        val bottomBar = FrameLayout(this).apply {
            setPadding(dp(24), dp(16), dp(24), dp(36))
        }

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

    private fun getBufferSeconds(): Int = prefs().getInt("buffer_segundos", 40)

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
                status.text = "Buffer ${getBufferSeconds()}s ativo"
                running = true
                handler.postDelayed({ if (minhaGeracao == geracao) startNextSegment(minhaGeracao) }, 500)
            } catch (e: Exception) {
                status.text = "Erro câmera: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }
    private fun startNextSegment(minhaGeracao: Int) {
        if (!running || minhaGeracao != geracao) return
        val vc = videoCapture ?: return
        val file = File(cacheDir, "seg_${System.currentTimeMillis()}.mp4")
        val opts = FileOutputOptions.Builder(file).build()
        var rec = vc.output.prepareRecording(this, opts)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            rec = rec.withAudioEnabled()
        }

        recording = rec.start(ContextCompat.getMainExecutor(this)) { e ->
            if (e is VideoRecordEvent.Finalize) {
                if (minhaGeracao != geracao) {
                    file.delete()
                    return@start
                }
                if (file.exists() && file.length() > 1000) {
                    chunks.addLast(file)
                }
                if (isCapturingLong) {
                    finalizeAndExportVideo()
                } else {
                    val maxChunks = Math.max(1, Math.ceil(getBufferSeconds() / 10.0).toInt())
                    while (chunks.size > maxChunks) {
                        chunks.removeFirst().delete()
                    }
                    val guardado = minOf(getBufferSeconds(), chunks.size * 10)
                    status.text = "Buffer: ${guardado}s prontos"
                    if (running) startNextSegment(minhaGeracao)
                }
            }
        }

        handler.postDelayed({
            if (minhaGeracao == geracao && !isCapturingLong) {
                try { recording?.stop() } catch (_: Exception) {}
            }
        }, 10000L)
    }

    private fun startLongRecording() {
        if (isCapturingLong || !running) return
        if (System.currentTimeMillis() - ultimoComando < 1500) return
        ultimoComando = System.currentTimeMillis()

        isCapturingLong = true
        updateRecordButtonUI()
        status.text = "● GRAVANDO (+${getBufferSeconds()}s)..."
        Toast.makeText(this, "Gravando! Fale PARAR ou toque no botão para salvar", Toast.LENGTH_SHORT).show()
    }

    private fun stopAndSaveRecording() {
        if (!isCapturingLong) return
        if (System.currentTimeMillis() - ultimoComando < 1500) return
        ultimoComando = System.currentTimeMillis()

        status.text = "Finalizando vídeo..."
        try {
            recording?.stop()
        } catch (_: Exception) {
            finalizeAndExportVideo()
        }
    }

    private fun finalizeAndExportVideo() {
        val list = chunks.toList()
        chunks.clear()
        isCapturingLong = false
        updateRecordButtonUI()

        if (list.isEmpty()) {
            status.text = "Nada gravado"
            if (running) startNextSegment(geracao)
            return
        }

        status.text = "Salvando vídeo..."
        Thread {
            try {
                val nome = "buffer_${System.currentTimeMillis()}.mp4"
                val out = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), nome)
                merge(list, out)
                list.forEach { it.delete() }

                val pasta = prefs().getString("pasta", null)
                if (pasta != null) {
                    val dir = DocumentFile.fromTreeUri(this, Uri.parse(pasta))
                    val novo = dir?.createFile("video/mp4", nome)
                    if (novo != null) {
                        contentResolver.openOutputStream(novo.uri)?.use { o ->
                            out.inputStream().use { it.copyTo(o) }
                        }
                    }
                }
                runOnUiThread {
                    status.text = "Salvo: $nome"
                    Toast.makeText(this, "Vídeo salvo com sucesso!", Toast.LENGTH_LONG).show()
                    if (running) startNextSegment(geracao)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Erro ao salvar: ${e.message}"
                    if (running) startNextSegment(geracao)
                }
            }
        }.start()
    }

    private fun merge(files: List<File>, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val trackMap = mutableMapOf<Int, Int>()
        var started = false
        var offsetUs = 0L

        for (f in files) {
            val ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            if (!started) {
                for (i in 0 until ex.trackCount) {
                    trackMap[i] = muxer.addTrack(ex.getTrackFormat(i))
                }
                muxer.start()
                started = true
            }
            var maxPts = 0L
            for (i in 0 until ex.trackCount) {
                ex.selectTrack(i)
                val buf = ByteBuffer.allocate(1024 * 1024)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.flags = ex.sampleFlags
                    info.presentationTimeUs = offsetUs + ex.sampleTime
                    if (ex.sampleTime > maxPts) maxPts = ex.sampleTime
                    muxer.writeSampleData(trackMap[i]!!, buf, info)
                    ex.advance()
                }
                ex.unselectTrack(i)
            }
            offsetUs += maxPts + 33333L
            ex.release()
        }
        muxer.stop()
        muxer.release()
    }

    private fun startVoice() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) { check(b); restart() }
            override fun onPartialResults(b: Bundle?) {
                if (prefs().getInt("sensibilidade", 50) >= 50) check(b)
            }
            override fun onError(e: Int) { restart() }
            fun check(b: Bundle?) {
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ")?.lowercase() ?: return
                val cmdIniciar = prefs().getString("comando", "salvar")?.lowercase() ?: "salvar"
                val cmdParar = prefs().getString("comando_parar", "parar")?.lowercase() ?: "parar"

                if (!isCapturingLong && cmdIniciar.isNotBlank() && t.contains(cmdIniciar)) {
                    startLongRecording()
                } else if (isCapturingLong && cmdParar.isNotBlank() && t.contains(cmdParar)) {
                    stopAndSaveRecording()
                }
            }
            fun restart() {
                handler.postDelayed({ try { sr.startListening(intent) } catch (_: Exception) {} }, 800)
            }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(r: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        try { sr.startListening(intent) } catch (_: Exception) {}
    }
}
