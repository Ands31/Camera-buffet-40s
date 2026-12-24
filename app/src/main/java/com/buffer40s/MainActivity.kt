package com.buffer40s
import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.*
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

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val root = FrameLayout(this)
        preview = PreviewView(this)
        root.addView(preview)
        status = TextView(this).apply { text="Pedindo permissões..."; setTextColor(-1); setBackgroundColor(0x88000000.toInt()); setPadding(24,12,24,12) }
        root.addView(status, FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val bar = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
        val save = Button(this).apply { text="SALVAR 40s"; textSize=20f; setOnClickListener{ saveBuffer() } }
        val flip = Button(this).apply { text="TROCAR CÂMERA"; setOnClickListener{ front=!front; startCamera() } }
        bar.addView(save); bar.addView(flip)
        root.addView(bar, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(root)
        val perms = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        if (perms.any{ ContextCompat.checkSelfPermission(this,it)!=PackageManager.PERMISSION_GRANTED })
            ActivityCompat.requestPermissions(this, perms, 1) else startAll()
    }
    override fun onRequestPermissionsResult(r:Int,p:Array<out String>,g:IntArray){ super.onRequestPermissionsResult(r,p,g); startAll() }
    private fun startAll(){
        try{ startForegroundService(Intent(this, BufferService::class.java)) }catch(e:Exception){}
        startCamera(); startVoice()
    }
    private fun startCamera(){
        running=false; recording?.stop(); recording=null
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val prev = Preview.Builder().build().also{ it.setSurfaceProvider(preview.surfaceProvider) }
            val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build()
            videoCapture = VideoCapture.withOutput(recorder)
            val selector = if(front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try{
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, prev, videoCapture)
                status.text="Buffer ativo: fale SALVAR ou toque no botão"
                running=true; handler.postDelayed({ nextChunk() }, 800)
            }catch(e:Exception){ status.text="Erro câmera: ${e.message}" }
        }, ContextCompat.getMainExecutor(this))
    }
    private fun nextChunk(){
        if(!running) return
        val vc = videoCapture ?: return
        val file = File(cacheDir, "chunk_${System.currentTimeMillis()}.mp4")
        val opts = FileOutputOptions.Builder(file).build()
        var rec = vc.output.prepareRecording(this, opts)
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
            rec = rec.withAudioEnabled()
        recording = rec.start(ContextCompat.getMainExecutor(this)){ e ->
            if(e is VideoRecordEvent.Finalize){
                if(file.exists() && file.length()>1000){
                    chunks.addLast(file)
                    while(chunks.size>8) chunks.removeFirst().delete()
                    status.text="Buffer: ${chunks.size*5}s guardados"
                }
                if(running) nextChunk()
            }
        }
        handler.postDelayed({ try{ recording?.stop() }catch(e:Exception){} }, 5000)
    }
    private fun saveBuffer(){
        if(chunks.isEmpty()){ Toast.makeText(this,"Aguarde gravar alguns segundos",Toast.LENGTH_SHORT).show(); return }
        val list = chunks.toList()
        status.text="Salvando últimos ${list.size*5}s..."
        Thread{
            try{
                val out = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "buffer40s_${System.currentTimeMillis()}.mp4")
                merge(list, out)
                runOnUiThread{ status.text="Salvo: ${out.name}"; Toast.makeText(this,"Vídeo salvo em Movies/Buffer40s",Toast.LENGTH_LONG).show() }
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
            override fun onPartialResults(b:Bundle?){ check(b) }
            override fun onError(e:Int){ restart() }
            fun check(b:Bundle?){
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ")?.lowercase() ?: return
                if(t.contains("salvar")) saveBuffer()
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
