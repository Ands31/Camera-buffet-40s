package com.buffer40s

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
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

        var currentVideoOffsetUs = 0L
        var lastVideoPtsUs = -1L
        var lastAudioPtsUs = -1L
        val buf = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()

        for (f in files) {
            val ex = MediaExtractor()
            ex.setDataSource(f.absolutePath)
            var clipVideoDurationUs = 0L
            var hasAudioInClip = false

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

                    val pts = maxOf(lastVideoPtsUs + 1000L, currentVideoOffsetUs + relTime)
                    lastVideoPtsUs = pts

                    info.offset = 0
                    info.size = size
                    info.flags = ex.sampleFlags
                    info.presentationTimeUs = pts
                    if (relTime > clipVideoDurationUs) clipVideoDurationUs = relTime

                    buf.position(0)
                    buf.limit(size)
                    muxer.writeSampleData(videoTrackIndex, buf, info)
                    ex.advance()
                }
                ex.unselectTrack(i)
            }
            if (audioTrackIndex != -1 && savedAudioFormat != null) {
                for (i in 0 until ex.trackCount) {
                    val format = ex.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                    if (!mime.startsWith("audio/")) continue

                    hasAudioInClip = true
                    ex.selectTrack(i)
                    var baseTimeUs = -1L
                    while (true) {
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) break
                        val sampleTime = ex.sampleTime
                        if (baseTimeUs == -1L) baseTimeUs = sampleTime
                        val relTime = maxOf(0L, sampleTime - baseTimeUs)

                        val pts = maxOf(lastAudioPtsUs + 1000L, currentVideoOffsetUs + relTime)
                        lastAudioPtsUs = pts

                        info.offset = 0
                        info.size = size
                        info.flags = 0
                        info.presentationTimeUs = pts

                        buf.position(0)
                        buf.limit(size)
                        muxer.writeSampleData(audioTrackIndex, buf, info)
                        ex.advance()
                    }
                    ex.unselectTrack(i)
                }

                if (!hasAudioInClip && clipVideoDurationUs > 0L) {
                    val targetDurationUs = clipVideoDurationUs + 33333L
                    lastAudioPtsUs = encodeRealSilence(
                        muxer,
                        audioTrackIndex,
                        savedAudioFormat,
                        currentVideoOffsetUs,
                        targetDurationUs,
                        lastAudioPtsUs
                    )
                }
            }

            if (clipVideoDurationUs > 0L) {
                currentVideoOffsetUs += clipVideoDurationUs + 33333L
            }
            ex.release()
        }

        muxer.stop()
        muxer.release()
    }

    private fun encodeRealSilence(
        muxer: MediaMuxer,
        trackIndex: Int,
        sourceFormat: MediaFormat,
        startOffsetUs: Long,
        durationUs: Long,
        initialLastPtsUs: Long
    ): Long {
        var lastPts = initialLastPtsUs
        val sampleRate = if (sourceFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else 44100
        val channelCount = if (sourceFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else 1
        val bitRate = if (sourceFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
            sourceFormat.getInteger(MediaFormat.KEY_BIT_RATE)
        } else 96000

        val cleanFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(cleanFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val bytesPerSecond = sampleRate * channelCount * 2L
        val totalBytesToFeed = (durationUs * bytesPerSecond) / 1_000_000L
        var bytesFed = 0L
        var inputDone = false
        var outputDone = false
        val outInfo = MediaCodec.BufferInfo()
        val writeInfo = MediaCodec.BufferInfo()

        while (!outputDone) {
            if (!inputDone) {
                val inIdx = encoder.dequeueInputBuffer(5000L)
                if (inIdx >= 0) {
                    val inBuf = encoder.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        val remaining = totalBytesToFeed - bytesFed
                        if (remaining <= 0L) {
                            val ptsUs = (bytesFed * 1_000_000L) / bytesPerSecond
                            encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val chunk = minOf(remaining, inBuf.capacity().toLong()).toInt()
                            inBuf.put(ByteArray(chunk))
                            val ptsUs = (bytesFed * 1_000_000L) / bytesPerSecond
                            encoder.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                            bytesFed += chunk
                        }
                    }
                }
            }

            val outIdx = encoder.dequeueOutputBuffer(outInfo, 5000L)
            if (outIdx >= 0) {
                if ((outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true
                }
                if (outInfo.size > 0 && (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null) {
                        val pts = maxOf(lastPts + 1000L, startOffsetUs + outInfo.presentationTimeUs)
                        lastPts = pts

                        outBuf.position(outInfo.offset)
                        outBuf.limit(outInfo.offset + outInfo.size)

                        writeInfo.offset = outInfo.offset
                        writeInfo.size = outInfo.size
                        writeInfo.flags = 0
                        writeInfo.presentationTimeUs = pts

                        muxer.writeSampleData(trackIndex, outBuf, writeInfo)
                    }
                }
                encoder.releaseOutputBuffer(outIdx, false)
            }
        }

        encoder.stop()
        encoder.release()
        return lastPts
    }
}
