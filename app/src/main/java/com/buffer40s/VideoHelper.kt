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
        var savedAudioFormat: MediaFormat? = null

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
                    savedAudioFormat = format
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

        // Ancora a faixa de áudio em 00:00 com um quadro silencioso para o player não cortar o buffer inicial
        if (audioTrackIndex != -1 && savedAudioFormat != null) {
            writeSilentAudioAnchor(muxer, audioTrackIndex, savedAudioFormat)
        }

        var currentOffsetUs = 0L
        val buf = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()

        for (f in files) {
            val ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            var clipDurationUs = 0L

            for (i in 0 until ex.trackCount) {
                val format = ex.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (!mime.startsWith("video/")) continue

                ex.selectTrack(i)
                var baseTimeUs = -1L
                while (true) {
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break
                    val sampleTime = ex.sampleTime
                    if (baseTimeUs == -1L) baseTimeUs = sampleTime
                    val relTime = maxOf(0L, sampleTime - baseTimeUs)

                    info.offset = 0
                    info.size = size
                    info.flags = ex.sampleFlags
                    info.presentationTimeUs = currentOffsetUs + relTime
                    if (relTime > clipDurationUs) clipDurationUs = relTime

                    muxer.writeSampleData(videoTrackIndex, buf, info)
                    ex.advance()
                }
                ex.unselectTrack(i)
            }

            if (audioTrackIndex != -1) {
                for (i in 0 until ex.trackCount) {
                    val format = ex.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                    if (!mime.startsWith("audio/")) continue

                    ex.selectTrack(i)
                    var baseTimeUs = -1L
                    while (true) {
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) break
                        val sampleTime = ex.sampleTime
                        if (baseTimeUs == -1L) baseTimeUs = sampleTime
                        val relTime = maxOf(0L, sampleTime - baseTimeUs)

                        info.offset = 0
                        info.size = size
                        info.flags = ex.sampleFlags
                        info.presentationTimeUs = maxOf(25000L, currentOffsetUs + relTime)

                        muxer.writeSampleData(audioTrackIndex, buf, info)
                        ex.advance()
                    }
                    ex.unselectTrack(i)
                }
            }

            if (clipDurationUs > 0L) {
                currentOffsetUs += clipDurationUs + 33333L
            }
            ex.release()
        }

        muxer.stop()
        muxer.release()
    }

    private fun writeSilentAudioAnchor(muxer: MediaMuxer, trackIndex: Int, format: MediaFormat) {
        try {
            val mime = format.getString(MediaFormat.KEY_MIME) ?: MediaFormat.MIMETYPE_AUDIO_AAC
            val encoder = MediaCodec.createEncoderByType(mime)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            val inIdx = encoder.dequeueInputBuffer(5000L)
            if (inIdx >= 0) {
                val inBuf = encoder.getInputBuffer(inIdx)
                inBuf?.clear()
                val zeros = ByteArray(minOf(2048, inBuf?.capacity() ?: 2048))
                inBuf?.put(zeros)
                encoder.queueInputBuffer(inIdx, 0, zeros.size, 0L, 0)
            }

            val outInfo = MediaCodec.BufferInfo()
            var outIdx = encoder.dequeueOutputBuffer(outInfo, 5000L)
            while (outIdx >= 0) {
                if (outInfo.size > 0 && (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null) {
                        outInfo.presentationTimeUs = 0L
                        muxer.writeSampleData(trackIndex, outBuf, outInfo)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    break
                }
                encoder.releaseOutputBuffer(outIdx, false)
                outIdx = encoder.dequeueOutputBuffer(outInfo, 5000L)
            }

            encoder.stop()
            encoder.release()
        } catch (_: Exception) {}
    }
}
