// AX-HUD: video monitor, HUD and voice announcer for the RadioMaster AX12.
// Copyright (C) 2026 eminesrefakbay
// SPDX-License-Identifier: GPL-3.0-or-later
// With the additional permission for the RadioMaster AX SDK described in the LICENSE file.

package dev.ax12.announcer

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.os.SystemClock
import android.view.Surface
import java.io.File

/**
 * Records the camera's picture to an MP4 file. The encoder is a second output of the camera session ([prepare] gives its surface), and it
 * runs for as long as the session does, so starting a recording is instant and never restarts the camera: [setWanted] only decides whether
 * the encoded pictures are written to a file. A file starts at the next key frame and is named after the wall-clock time of that frame, which
 * is what lets the replay line the video up with a flight log. The video is the clean camera picture (no overlay).
 */
class VideoRecorder(private val dir: File) {

    private inner class Run(val codec: MediaCodec, val surface: Surface) {
        @Volatile var stop = false
        var thread: Thread? = null
    }

    @Volatile private var run: Run? = null
    @Volatile private var wanted = false
    @Volatile private var blocked = false
    @Volatile private var recording = false
    @Volatile private var startedAt = 0L
    @Volatile private var lastFile: File? = null
    @Volatile var rotation = 0

    /** A short problem text (storage almost full, the encoder failed), or an empty text. */
    @Volatile var error = ""
        private set

    fun isRecording(): Boolean = recording
    fun elapsedMs(): Long = if (recording) SystemClock.elapsedRealtime() - startedAt else 0L
    fun file(): File? = lastFile

    /** Start or stop writing to a file. After a stop for lack of space the recorder stays stopped until it is asked to stop once. */
    fun setWanted(on: Boolean) {
        if (!on) blocked = false
        wanted = on && !blocked
    }

    /** Makes the encoder for a camera stream of this size and returns the surface the camera must also write to, or null. */
    fun prepare(w: Int, h: Int): Surface? {
        release()
        return try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            format.setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * 60 * 0.08).toInt().coerceIn(4_000_000, 20_000_000))
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            val r = Run(codec, surface)
            run = r
            r.thread = Thread { drain(r) }.also { it.isDaemon = true; it.name = "ax-rec"; it.start() }
            error = ""
            surface
        } catch (e: Exception) {
            error = tr("Recording is not possible: {0}", e.message ?: e.javaClass.simpleName)
            null
        }
    }

    /** Ends the file and frees the encoder; the work is done on a thread of its own, so the camera is not held up. */
    fun release() {
        val r = run ?: return
        run = null
        r.stop = true
        Thread {
            try { r.thread?.join(2000) } catch (e: InterruptedException) { }
            try { r.codec.stop() } catch (e: Exception) { }
            try { r.codec.release() } catch (e: Exception) { }
            try { r.surface.release() } catch (e: Exception) { }
        }.start()
    }

    private fun drain(r: Run) {
        val codec = r.codec
        val info = MediaCodec.BufferInfo()
        var format: MediaFormat? = null
        var muxer: MediaMuxer? = null
        var track = -1
        var base = 0L
        var out: File? = null
        var lastSyncRequest = 0L
        var lastSpaceCheck = 0L

        fun finish() {
            val m = muxer ?: return
            muxer = null
            recording = false
            try { m.stop() } catch (e: Exception) { out?.delete() }
            try { m.release() } catch (e: Exception) { }
            RecordingStore.prune(dir, RecordingStore.KEEP)
        }

        try {
            while (!r.stop) {
                val want = wanted
                if (!want && muxer != null) finish()
                val now = SystemClock.elapsedRealtime()
                if (want && muxer == null && format != null && now - lastSyncRequest > 400) {      // do not wait for the next key frame
                    lastSyncRequest = now
                    try { codec.setParameters(Bundle().also { it.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (e: Exception) { }
                }
                if (muxer != null && now - lastSpaceCheck > 2000) {
                    lastSpaceCheck = now
                    if (dir.usableSpace < MIN_FREE_BYTES) {
                        error = tr("Recording stopped: storage almost full")
                        blocked = true
                        wanted = false
                        finish()
                    }
                }
                val i = codec.dequeueOutputBuffer(info, 20_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = codec.outputFormat
                } else if (i >= 0) {
                    val buf = codec.getOutputBuffer(i)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    if (!isConfig && info.size > 0 && buf != null) {
                        if (wanted && muxer == null && format != null && isKey && dir.usableSpace >= MIN_FREE_BYTES) {
                            if (!dir.isDirectory) dir.mkdirs()
                            val wall = System.currentTimeMillis()
                            val f = File(dir, RecordingStore.nameFor(wall))
                            try {
                                val m = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                                val hint = ((rotation % 360) + 360) % 360
                                if (hint % 90 == 0) m.setOrientationHint(hint)
                                track = m.addTrack(format!!)
                                m.start()
                                muxer = m
                                out = f
                                lastFile = f
                                base = info.presentationTimeUs
                                startedAt = SystemClock.elapsedRealtime()
                                recording = true
                                error = ""
                            } catch (e: Exception) {
                                error = tr("Recording is not possible: {0}", e.message ?: e.javaClass.simpleName)
                                blocked = true
                                wanted = false
                            }
                        }
                        val m = muxer
                        if (m != null) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            info.presentationTimeUs = (info.presentationTimeUs - base).coerceAtLeast(0L)
                            try { m.writeSampleData(track, buf, info) } catch (e: Exception) {
                                error = tr("Recording is not possible: {0}", e.message ?: e.javaClass.simpleName)
                                blocked = true
                                wanted = false
                                finish()
                            }
                        }
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } catch (e: Exception) {
            error = tr("Recording is not possible: {0}", e.message ?: e.javaClass.simpleName)
        } finally {
            finish()
            recording = false
        }
    }

    private companion object {
        const val MIN_FREE_BYTES = 500L * 1024 * 1024
    }
}
