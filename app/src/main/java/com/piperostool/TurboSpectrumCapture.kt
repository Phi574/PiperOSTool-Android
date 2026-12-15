package com.piperostool

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.Visualizer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** Captures the actual output mix, or the microphone if the ROM rejects session 0. */
internal class TurboSpectrumCapture(private val onLevels: (FloatArray) -> Unit) {
    private var visualizer: Visualizer? = null
    @Volatile private var recording = false
    private var recorder: AudioRecord? = null
    private var worker: Thread? = null

    fun start(fps: Int): Boolean {
        stop()
        val rate = fps.coerceIn(1, 164)
        val output = runCatching {
            val v = Visualizer(0)
            try {
                val range = Visualizer.getCaptureSizeRange()
                val size = 1024.coerceIn(range[0], range[1])
                check(v.setCaptureSize(size) == Visualizer.SUCCESS)
                val listener = object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, data: ByteArray?, samplingRate: Int) = Unit
                    override fun onFftDataCapture(v: Visualizer?, data: ByteArray?, samplingRate: Int) {
                        if (data != null && samplingRate > 0) onLevels(fftLevels(data, samplingRate / 1000.0))
                    }
                }
                check(v.setDataCaptureListener(listener, (rate * 1000).coerceAtMost(Visualizer.getMaxCaptureRate()), false, true) == Visualizer.SUCCESS)
                check(v.setEnabled(true) == Visualizer.SUCCESS)
                visualizer = v
                true
            } catch (e: Exception) { v.release(); throw e }
        }.getOrDefault(false)
        return output || startMicrophone(rate)
    }

    private fun fftLevels(data: ByteArray, sampleRate: Double): FloatArray {
        val n = data.size
        return FloatArray(32) { band ->
            val low = (40.0 * (400.0).pow(band / 32.0) * n / sampleRate).toInt().coerceIn(1, n / 2 - 1)
            val high = (40.0 * (400.0).pow((band + 1) / 32.0) * n / sampleRate).toInt().coerceIn(low, n / 2 - 1)
            var peak = 0.0
            for (bin in low..high) {
                val re = data[2 * bin].toDouble(); val im = data[2 * bin + 1].toDouble()
                peak = maxOf(peak, sqrt(re * re + im * im))
            }
            (ln(1 + peak) / ln(145.0)).toFloat().coerceIn(0f, 1f)
        }
    }

    private fun startMicrophone(fps: Int): Boolean = runCatching {
        val sampleRate = 44100
        val size = 1024
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, size * 4))
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return@runCatching false }
        try { record.startRecording() } catch (e: Exception) { record.release(); throw e }
        recorder = record; recording = true
        val coefficients = DoubleArray(32) { 2 * cos(2 * PI * 40 * 400.0.pow(it / 31.0) / sampleRate) }
        worker = Thread({
            val samples = ShortArray(size)
            var lastFrame = 0L
            try {
                while (recording) {
                    val count = record.read(samples, 0, size, AudioRecord.READ_BLOCKING)
                    if (count <= 0) break
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastFrame < 1000L / fps) continue
                    lastFrame = now
                    val levels = FloatArray(32) { band ->
                        var s1 = 0.0; var s2 = 0.0
                        for (i in 0 until count) {
                            val s0 = samples[i] / 32768.0 + coefficients[band] * s1 - s2
                            s2 = s1; s1 = s0
                        }
                        val power = (s1 * s1 + s2 * s2 - coefficients[band] * s1 * s2).coerceAtLeast(0.0)
                        (ln(1 + sqrt(power)) / ln(100.0)).toFloat().coerceIn(0f, 1f)
                    }
                    onLevels(levels)
                }
            } finally {
                runCatching { record.stop() }; record.release()
            }
        }, "TurboSoundSpectrum").apply { isDaemon = true; start() }
        true
    }.getOrDefault(false)

    fun stop() {
        visualizer?.let { v -> runCatching { v.setEnabled(false) }; runCatching { v.release() } }
        visualizer = null
        recording = false
        runCatching { recorder?.stop() }
        recorder = null
        worker = null
    }
}
