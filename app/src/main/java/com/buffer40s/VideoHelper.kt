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

        var currentOffsetUs = 0L
        var lastAudioEndUs = 0L
        val buf = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()

        for (f in files) {
            val ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            var clipDurationUs = 0L
            var hasAudioInClip = false

            // 1. Copia a faixa de VÍDEO do segmento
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

            // 2. Copia a faixa de ÁUDIO se existir neste segmento
            if (audioTrackIndex != -1 && savedAudioFormat != null) {
                for (i in 0 until ex.trackCount) {
                    val format = ex.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                    if (!mime.startsWith("audio/")) continue

                    hasAudioInClip = true
                    // Preenche com silêncio contínuo todo o tempo do buffer antes deste clipe com áudio
                    if (currentOffsetUs > lastAudioEndUs) {
                        lastAudioEndUs = fillSilentAudioRange(
                            muxer,
                            audioTrackIndex,
                            savedAudioFormat,
                            lastAudioEndUs,
                            currentOffsetUs
                        )
                    }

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
                        val pts = maxOf(lastAudioEndUs, currentOffsetUs + relTime)
                        info.presentationTimeUs = pts
                        lastAudioEndUs = pts + 21333L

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

    private fun fillSilentAudioRange(
        muxer: MediaMuxer,
        trackIndex: Int,
        format: MediaFormat,
        startUs: Long,
        endUs: Long
    ): Long {
        var currentPts = startUs
        try {
            val mime = format.getString(MediaFormat.KEY_MIME) ?: MediaFormat.MIMETYPE_AUDIO_AAC
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            val channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1

            // Duração exata de 1 frame AAC (1024 amostras) em microssegundos
            val frameDurationUs = (1024L * 1_000_000L) / sampleRate
            val bytesPerFrame = 1024 * 2 * channelCount

            val encoder = MediaCodec.createEncoderByType(mime)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            // Gera 1 pacote silencioso codificado em AAC e reutiliza ao longo do intervalo
            var silentPacket: ByteArray? = null
            val inIdx = encoder.dequeueInputBuffer(10000L)
            if (inIdx >= 0) {
                val inBuf = encoder.getInputBuffer(inIdx)
                inBuf?.clear()
                val size = minOf(bytesPerFrame, inBuf?.capacity() ?: bytesPerFrame)
                inBuf?.put(ByteArray(size))
                encoder.queueInputBuffer(inIdx, 0, size, 0L, 0)
            }

            val outInfo = MediaCodec.BufferInfo()
            var outIdx = encoder.dequeueOutputBuffer(outInfo, 10000L)
            while (outIdx >= 0) {
                if (outInfo.size > 0 && (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null) {
                        val arr = ByteArray(outInfo.size)
                        outBuf.position(outInfo.offset)
                        outBuf.get(arr)
                        silentPacket = arr
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    break
                }
                encoder.releaseOutputBuffer(outIdx, false)
                outIdx = encoder.dequeueOutputBuffer(outInfo, 10000L)
            }

            encoder.stop()
            encoder.release()

            if (silentPacket != null) {
                val packetBuf = ByteBuffer.wrap(silentPacket)
                val writeInfo = MediaCodec.BufferInfo()
                while (currentPts < endUs) {
                    packetBuf.position(0)
                    writeInfo.offset = 0
                    writeInfo.size = silentPacket.size
                    writeInfo.flags = MediaCodec.BUFFER_FLAG_SYNC_FRAME
                    writeInfo.presentationTimeUs = currentPts
                    muxer.writeSampleData(trackIndex, packetBuf, writeInfo)
                    currentPts += frameDurationUs
                }
            }
        } catch (_: Exception) {}
        return currentPts
    }
}
