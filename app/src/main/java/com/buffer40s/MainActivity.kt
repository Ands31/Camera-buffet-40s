package com.buffer40s

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
    private lateinit var thumbContainer: FrameLayout
    private lateinit var thumbImage: ImageView

    private var camera: Camera? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private var front = false
    private var flashOn = false
    private val chunks = ArrayDeque<File>()
    private val handler = Handler(Looper.getMainLooper())

    private var running = false
    private var isCapturingLong = false
    private var geracao = 0
    private var ultimoComando = 0L
    private var lastSavedUri: Uri? = null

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
            textSize = 20f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(0x66000000)
                cornerRadius = dp(20).toFloat()
            }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        }

        val btnFechar = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(0xAA991B1B.toInt())
                cornerRadius = dp(20).toFloat()
            }
            setOnClickListener {
                encerrarAplicativoCompletamente()
            }
        }

        topBar.addView(btnFlash)
        topBar.addView(status, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(8); marginEnd = dp(8)
        })
        topBar.addView(btnConfig)
        topBar.addView(btnFechar, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(8)
        })
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottomBar = FrameLayout(this).apply {
            setPadding(dp(24), dp(16), dp(24), dp(36))
        }
        thumbContainer = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(0xAA000000.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(2), Color.WHITE)
            }
            setPadding(dp(2), dp(2), dp(2), dp(2))
            setOnClickListener { openLastVideo() }
        }
        thumbImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val playBadge = TextView(this).apply {
            text = "▶"
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        thumbContainer.addView(thumbImage, FrameLayout.LayoutParams(-1, -1))
        thumbContainer.addView(playBadge, FrameLayout.LayoutParams(-1, -1))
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

        bottomBar.addView(thumbContainer, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.START or Gravity.CENTER_VERTICAL))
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

    private fun encerrarAplicativoCompletamente() {
        try {
            running = false
            isCapturingLong = false
            geracao++
            handler.removeCallbacksAndMessages(null)

            try { recording?.stop() } catch (_: Exception) {}
            recording = null
            chunks.forEach { it.delete() }
            chunks.clear()

            try {
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
            } catch (_: Exception) {}
            speechRecognizer = null

            try {
                camera?.cameraControl?.enableTorch(false)
                ProcessCameraProvider.getInstance(this).get().unbindAll()
            } catch (_: Exception) {}

            stopService(Intent(this, BufferService::class.java))
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            finishAndRemoveTask()
            android.os.Process.killProcess(android.os.Process.myPid())
            System.exit(0)
        }
    }

    private fun openLastVideo() {
        val uri = lastSavedUri ?: return
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Não foi possível abrir o player: ${e.message}", Toast.LENGTH_SHORT).show()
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
                status.text = "🎤 Buffer ${getBufferSeconds()}s | Fale SALVAR"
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
        val rec = vc.output.prepareRecording(this, opts)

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
                    status.text = "🎤 Buffer: ${guardado}s | Fale SALVAR"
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

    private fun playBeep(isStart: Boolean) {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            if (isStart) {
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
                handler.postDelayed({ tone.release() }, 400)
            } else {
                tone.startTone(ToneGenerator.TONE_CDMA_CONFIRM, 450)
                handler.postDelayed({ tone.release() }, 550)
            }
        } catch (_: Exception) {}
    }

    private fun startLongRecording() {
        if (isCapturingLong || !running) return
        if (System.currentTimeMillis() - ultimoComando < 1500) return
        ultimoComando = System.currentTimeMillis()

        isCapturingLong = true
        playBeep(true)
        updateRecordButtonUI()
        status.text = "● GRAVANDO (+${getBufferSeconds()}s) | Fale PARAR"
        Toast.makeText(this, "Gravando! Fale PARAR ou toque no botão para salvar", Toast.LENGTH_SHORT).show()
    }

    private fun stopAndSaveRecording() {
        if (!isCapturingLong) return
        if (System.currentTimeMillis() - ultimoComando < 1500) return
        ultimoComando = System.currentTimeMillis()

        playBeep(false)
        status.text = "Finalizando vídeo..."
        try {
            recording?.stop()
        } catch (_: Exception) {
            finalizeAndExportVideo()
        }
    }

    private fun generateThumbnail(file: File): Bitmap? {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val bmp = retriever.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            retriever.release()
            bmp
        } catch (_: Exception) {
            null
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
                val nome = "pescador_${System.currentTimeMillis()}.mp4"
                val out = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), nome)
                merge(list, out)
                list.forEach { it.delete() }

                val thumbBmp = generateThumbnail(out)
                var finalUri: Uri? = null

                val pasta = prefs().getString("pasta", null)
                if (pasta != null) {
                    val dir = DocumentFile.fromTreeUri(this, Uri.parse(pasta))
                    val novo = dir?.createFile("video/mp4", nome)
                    if (novo != null) {
                        contentResolver.openOutputStream(novo.uri)?.use { o ->
                            out.inputStream().use { it.copyTo(o) }
                        }
                        finalUri = novo.uri
                    }
                }
                if (finalUri == null) {
                    finalUri = Uri.fromFile(out)
                }
                lastSavedUri = finalUri

                runOnUiThread {
                    if (thumbBmp != null) {
                        thumbImage.setImageBitmap(thumbBmp)
                        thumbContainer.visibility = View.VISIBLE
                    }
                    status.text = "Salvo! Toque na miniatura para ver"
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
        runOnUiThread {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                status.text = "Voz indisponível neste aparelho"
                return@runOnUiThread
            }
            try {
                speechRecognizer?.destroy()
                val sr = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer = sr

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }

                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) {
                        if (!isCapturingLong) status.text = "🎤 Buffer ${getBufferSeconds()}s | Fale SALVAR"
                    }
                    override fun onResults(b: Bundle?) {
                        check(b)
                        restart(300L)
                    }
                    override fun onPartialResults(b: Bundle?) {
                        check(b)
                    }
                    override fun onError(e: Int) {
                        if (e != SpeechRecognizer.ERROR_NO_MATCH && e != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            status.text = "🎤 Mic cód $e..."
                        }
                        restart(1000L)
                    }
                    fun check(b: Bundle?) {
                        val lista = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                        val t = lista.joinToString(" ").lowercase()
                        val cmdIniciar = prefs().getString("comando", "salvar")?.lowercase() ?: "salvar"
                        val cmdParar = prefs().getString("comando_parar", "parar")?.lowercase() ?: "parar"

                        if (!isCapturingLong && (t.contains(cmdIniciar) || t.contains("salva") || t.contains("gravar"))) {
                            startLongRecording()
                        } else if (isCapturingLong && (t.contains(cmdParar) || t.contains("para") || t.contains("parou"))) {
                            stopAndSaveRecording()
                        }
                    }
                    private val restartRunnable = Runnable {
                        try {
                            sr.cancel()
                            sr.startListening(intent)
                        } catch (_: Exception) {
                            startVoice()
                        }
                    }
                    fun restart(delayMs: Long) {
                        handler.removeCallbacks(restartRunnable)
                        handler.postDelayed(restartRunnable, delayMs)
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(r: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                })
                sr.startListening(intent)
            } catch (e: Exception) {
                status.text = "Erro voz: ${e.message}"
            }
        }
    }
}
