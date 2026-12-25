package com.buffer40s
import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.*
import android.speech.*
import android.view.Gravity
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
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var front = false
    private val chunks = ArrayDeque<File>()
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var geracao = 0
    private var ultimoSave = 0L

    private fun prefs() = getSharedPreferences("config", MODE_PRIVATE)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        front = prefs().getBoolean("frontal", false)
        val root = FrameLayout(this)
        preview = PreviewView(this)
        root.addView(preview)
        status = TextView(this).apply { text="Pedindo permissões..."; setTextColor(-1); setBackgroundColor(0x88000000.toInt()); setPadding(24,12,24,12) }
        root.addView(status, FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val bar = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
        val save = Button(this).apply { text="SALVAR 40s"; textSize=18f; setOnClickListener{ saveBuffer() } }
        val flip = Button(this).apply { text="TROCAR CÂMERA"; setOnClickListener{
            front=!front
            prefs().edit().putBoolean("frontal", front).apply()
            startCamera()
        } }
        val config = Button(this).apply { text="⚙"; textSize=20f; setOnClickListener{
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        } }
        bar.addView(save); bar.addView(flip); bar.addView(config)
        root.addView(bar, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(root)
        val perms = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        if (perms.any{ ContextCompat.checkSelfPermission(this,it)!=PackageManager.PERMISSION_GRANTED })
            ActivityCompat.requestPermissions(this, perms, 1) else startAll()
    }
    override fun onRequestPermissionsResult(r:Int,p:Array<out String>,g:IntArray){ super.onRequestPermissionsResult(r,p,g); startAll() }
    override fun onResume(){ super.onResume(); front = prefs().getBoolean("frontal", front) }
    private fun startAll(){
        try{ startForegroundService(Intent(this, BufferService::class.java)) }catch(e:Exception){}
        startCamera(); startVoice()
    }
    private fun startCamera(){
        val minhaGeracao = ++geracao
        running=false
        handler.removeCallbacksAndMessages(null)
        try{ recording?.stop() }catch(e:Exception){}
        recording=null
        chunks.forEach{ it.delete() }; chunks.clear()
        status.text="Trocando câmera..."
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if(minhaGeracao != geracao) return@addListener
            val provider = future.get()
            val prev = Preview.Builder().build().also{ it.setSurfaceProvider(preview.surfaceProvider) }
            val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build()
            videoCapture = VideoCapture.withOutput(recorder)
            val selector = if(front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try{
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, prev, videoCapture)
                val cmd = prefs().getString("comando","salvar")
                status.text="Buffer ativo: fale ${cmd?.uppercase()} ou toque no botão"
                running=true
                handler.postDelayed({ if(minhaGeracao==geracao) nextChunk(minhaGeracao) }, 800)
            }catch(e:Exception){ status.text="Erro câmera: ${e.message}" }
        }, ContextCompat.getMainExecutor(this))
    }
    private fun nextChunk(minhaGeracao:Int){
        if(!running || minhaGeracao != geracao) return
        val vc = videoCapture ?: return
        val file = File(cacheDir, "chunk_${System.currentTimeMillis()}.mp4")
        val opts = FileOutputOptions.Builder(file).build()
        var rec = vc.output.prepareRecording(this, opts)
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
            rec = rec.withAudioEnabled()
        recording = rec.start(ContextCompat.getMainExecutor(this)){ e ->
            if(e is VideoRecordEvent.Finalize){
                if(minhaGeracao != geracao){ file.delete(); return@start }
                if(file.exists() && file.length()>1000){
                    chunks.addLast(file)
                    while(chunks.size>8) chunks.removeFirst().delete()
                    status.text="Buffer: ${chunks.size*5}s guardados"
                }
                if(running) nextChunk(minhaGeracao)
            }
        }
        handler.postDelayed({ if(minhaGeracao==geracao) try{ recording?.stop() }catch(e:Exception){} }, 5000)
    }
    private fun saveBuffer(){
        if(System.currentTimeMillis()-ultimoSave < 3000) return
        ultimoSave = System.currentTimeMillis()
        if(chunks.isEmpty()){ Toast.makeText(this,"Aguarde gravar alguns segundos",Toast.LENGTH_SHORT).show(); return }
        val list = chunks.toList()
        status.text="Salvando últimos ${list.size*5}s..."
        Thread{
            try{
                val nome = "buffer40s_${System.currentTimeMillis()}.mp4"
                val out = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), nome)
                merge(list, out)
                val pasta = prefs().getString("pasta", null)
                if(pasta != null){
                    val dir = DocumentFile.fromTreeUri(this, Uri.parse(pasta))
                    val novo = dir?.createFile("video/mp4", nome)
                    if(novo != null){
                        contentResolver.openOutputStream(novo.uri)?.use{ o -> out.inputStream().use{ it.copyTo(o) } }
                    }
                }
                runOnUiThread{ status.text="Salvo: $nome"; Toast.makeText(this,"Vídeo salvo",Toast.LENGTH_LONG).show() }
            }catch(e:Exception){ runOnUiThread{ status.text="Erro ao salvar: ${e.message}" } }
        }.start()
    }
    private fun merge(files:List<File>, out:File){
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val trackMap = mutableMapOf<Int,Int>()
        var started=false; var offsetUs=0L
        for(f in files){
            val ex = MediaExtractor(); ex.setDataSource(f.absolutePath)
            if(!started){
                for(i in 0 until ex.trackCount) trackMap[i]=muxer.addTrack(ex.getTrackFormat(i))
                muxer.start(); started=true
            }
            var maxPts=0L
            for(i in 0 until ex.trackCount){
                ex.selectTrack(i)
                val buf = ByteBuffer.allocate(1024*1024)
                val info = MediaCodec.BufferInfo()
                while(true){
                    val size = ex.readSampleData(buf,0)
                    if(size<0) break
                    info.offset=0; info.size=size; info.flags=ex.sampleFlags
                    info.presentationTimeUs = offsetUs + ex.sampleTime
                    if(ex.sampleTime>maxPts) maxPts=ex.sampleTime
                    muxer.writeSampleData(trackMap[i]!!, buf, info)
                    ex.advance()
                }
                ex.unselectTrack(i)
            }
            offsetUs += maxPts + 40000
            ex.release()
        }
        muxer.stop(); muxer.release()
    }
    private fun startVoice(){
        if(!SpeechRecognizer.isRecognitionAvailable(this)) return
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        sr.setRecognitionListener(object: RecognitionListener{
            override fun onResults(b:Bundle?){ check(b); restart() }
            override fun onPartialResults(b:Bundle?){
                // Sensibilidade alta aceita resultado parcial, baixa só o final
                if(prefs().getInt("sensibilidade",50) >= 50) check(b)
            }
            override fun onError(e:Int){ restart() }
            fun check(b:Bundle?){
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ")?.lowercase() ?: return
                val cmd = prefs().getString("comando","salvar")?.lowercase() ?: "salvar"
                if(cmd.isNotBlank() && t.contains(cmd)) saveBuffer()
            }
            fun restart(){ handler.postDelayed({ try{ sr.startListening(intent) }catch(e:Exception){} }, 700) }
            override fun onReadyForSpeech(p:Bundle?){}
            override fun onBeginningOfSpeech(){}
            override fun onRmsChanged(r:Float){}
            override fun onBufferReceived(b:ByteArray?){}
            override fun onEndOfSpeech(){}
            override fun onEvent(t:Int,p:Bundle?){}
        })
        try{ sr.startListening(intent) }catch(e:Exception){}
    }
}
