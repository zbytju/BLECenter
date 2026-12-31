package com.blecenter.app.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional ultra-low-overhead silent audio heartbeat to prevent extreme OEM background freezing.
 * Uses AudioAttributes.CONTENT_TYPE_SONIFICATION cleanly and yields immediately when an alarm plays.
 */
class SilentKeepAliveAudio {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread({
            val sampleRate = 8000
            val silence = ShortArray(sampleRate)
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(silence.size * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.setVolume(0f)
                track.play()
                while (running.get() && !Thread.currentThread().isInterrupted) {
                    track.write(silence, 0, silence.size)
                    Thread.sleep(2_000L)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }, "BLECenter-SilentKeepAlive").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        worker?.interrupt()
        worker = null
    }
}
