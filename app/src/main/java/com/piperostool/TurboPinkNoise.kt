package com.piperostool

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.random.Random

/** Quiet, bounded pink noise for an explicitly started A/B comparison. */
internal class TurboPinkNoise(context: Context, private val onStop: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var track: AudioTrack? = null
    private var focus: AudioFocusRequest? = null

    fun start(): Boolean = runCatching {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener({ change ->
                if (change <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post { onStop() }
            }, main).build()
        check(audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        focus = request
        try {
            val rate = 44100
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(min > 0)
            val player = AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(min, 4096)).setTransferMode(AudioTrack.MODE_STREAM).build()
            check(player.state == AudioTrack.STATE_INITIALIZED)
            track = player
            player.play(); running = true
            Thread({
                var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0
                var b4 = 0.0; var b5 = 0.0; var b6 = 0.0
                val samples = ShortArray(512)
                try {
                    while (running) {
                        for (i in samples.indices) {
                            val white = Random.nextDouble(-1.0, 1.0)
                            b0 = .99886*b0 + white*.0555179; b1 = .99332*b1 + white*.0750759
                            b2 = .96900*b2 + white*.1538520; b3 = .86650*b3 + white*.3104856
                            b4 = .55000*b4 + white*.5329522; b5 = -.7616*b5 - white*.0168980
                            val pink = b0+b1+b2+b3+b4+b5+b6+white*.5362
                            b6 = white*.115926
                            samples[i] = (pink * 420).toInt().coerceIn(-1800, 1800).toShort()
                        }
                        if (player.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING) < 0) break
                    }
                } finally {
                    runCatching { player.stop() }; player.release()
                    main.post { if (running) onStop() }
                }
            }, "TurboPinkNoise").apply { isDaemon = true; start() }
        } catch (e: Exception) { stop(); throw e }
        true
    }.getOrDefault(false)

    fun stop() {
        running = false
        runCatching { track?.pause() }; runCatching { track?.flush() }
        track = null
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }; focus = null
    }
}
