package com.buffer40s

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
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

        val rotationDegrees = getVideoRotationDegrees(files.first())
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(rotationDegrees)

        var videoTrackIndex = -1
        var audioTrackIndex = -1

        for (f in files) {
            val ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            for (i in 0 until ex.trackCount) {
                val format = ex.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/") && videoTrackIndex == -1) {
                    videoTrackIndex = muxer.addTrack(format)
                } else if (mime.startsWith("audio/") && audioTrackIndex == -1) {
                    audioTrackIndex = muxer.addTrack(format)
                }
            }
            ex.release()
            if (videoTrackIndex != -1 && audioTrackIndex != -1) break
        }

        if (videoTrackIndex == -1) {
            muxer.release()
            return
        }

        muxer.start()
        var offsetUs = 0L
        val buf = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()

        for (f in files) {
            val ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            var maxDurationUs = 0L

            for (i in 0 until ex.trackCount) {
                val format = ex.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                val targetTrack = when {
                    mime.startsWith("video/") -> videoTrackIndex
                    mime.startsWith("audio/") -> audioTrackIndex
                    else -> -1
                }
                if (targetTrack == -1) continue

                ex.selectTrack(i)
                var baseTimeUs = -1L

                while (true) {
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break

                    val sampleTime = ex.sampleTime
                    if (baseTimeUs == -1L) baseTimeUs = sampleTime
                    val normalizedTime = maxOf(0L, sampleTime - baseTimeUs)

                    info.offset = 0
                    info.size = size
                    info.flags = ex.sampleFlags
                    info.presentationTimeUs = offsetUs + normalizedTime

                    if (normalizedTime > maxDurationUs) maxDurationUs = normalizedTime
                    muxer.writeSampleData(targetTrack, buf, info)
                    ex.advance()
                }
                ex.unselectTrack(i)
            }
            offsetUs += maxDurationUs + 33333L
            ex.release()
        }

        muxer.stop()
        muxer.release()
    }
}
