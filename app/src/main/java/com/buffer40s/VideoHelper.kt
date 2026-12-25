package com.buffer40s

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import java.io.File
import java.nio.ByteBuffer

object VideoHelper {

    fun getDisplayRotation(context: Context): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display?.rotation ?: Surface.ROTATION_0
            } else {
                @Suppress("DEPRECATION")
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                @Suppress("DEPRECATION")
                wm.defaultDisplay.rotation
            }
        } catch (_: Exception) {
            Surface.ROTATION_0
        }
    }

    fun getVideoRotationDegrees(file: File): Int {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            retriever.release()
            rot?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    fun mergeVideos(files: List<File>, out: File) {
        if (files.isEmpty()) return

        // Lê a orientação exata do primeiro segmento gravado (0, 90, 180 ou 270 graus)
        val rotationDegrees = getVideoRotationDegrees(files.first())

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(rotationDegrees)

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
}
