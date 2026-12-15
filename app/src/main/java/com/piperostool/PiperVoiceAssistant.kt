package com.piperostool

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/** Optional system assistant entry point. It never listens continuously. */
class PiperVoiceAssistant : VoiceInteractionService()

class PiperVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = PiperVoiceSession(this)
}

class PiperVoiceSession(context: android.content.Context) : VoiceInteractionSession(context) {
    private var recognizer: SpeechRecognizer? = null
    private var status: TextView? = null

    override fun onCreateContentView(): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            setBackgroundColor(PiperModernUi.surfaceColor(c))
            addView(TextView(c).apply {
                text = c.getString(R.string.phone_assistant_title)
                textSize = 22f
                setTextColor(PiperModernUi.textColor(c))
            })
            status = TextView(c).apply { setTextColor(PiperModernUi.secondaryTextColor(c)) }
            addView(status)
            addView(Button(c).apply {
                setText(R.string.phone_assistant_voice_open)
                setOnClickListener { openAssistant() }
            })
            addView(Button(c).apply {
                setText(R.string.phone_assistant_voice_listen)
                setOnClickListener { listenOnce() }
            })
        }
    }

    private fun openAssistant() {
        startAssistantActivity(Intent(context, PhoneAssistantActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun listenOnce() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            status?.setText(R.string.phone_assistant_voice_unavailable)
            return
        }
        runCatching {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { status?.setText(R.string.phone_assistant_voice_listening) }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) { status?.setText(R.string.phone_assistant_voice_unavailable); release() }
                    override fun onResults(results: Bundle?) {
                        val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (words.contains("trợ lý", true) || words.contains("phone assistant", true)) openAssistant()
                        else status?.setText(R.string.phone_assistant_voice_no_match)
                        release()
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
            }
        }.onFailure { status?.setText(R.string.phone_assistant_voice_unavailable); release() }
    }

    private fun release() { recognizer?.destroy(); recognizer = null }
    override fun onHide() { release(); super.onHide() }
    override fun onDestroy() { release(); super.onDestroy() }
}

/** Recognition endpoint required by the assistant role, backed by on-device recognition. */
class PiperRecognitionService : RecognitionService() {
    private var recognizer: SpeechRecognizer? = null

    override fun onStartListening(intent: Intent, callback: Callback) {
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            callback.error(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
            return
        }
        runCatching {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { runCatching { callback.readyForSpeech(params) } }
                    override fun onBeginningOfSpeech() { runCatching { callback.beginningOfSpeech() } }
                    override fun onRmsChanged(rmsdB: Float) { runCatching { callback.rmsChanged(rmsdB) } }
                    override fun onBufferReceived(buffer: ByteArray?) { if (buffer != null) runCatching { callback.bufferReceived(buffer) } }
                    override fun onEndOfSpeech() { runCatching { callback.endOfSpeech() } }
                    override fun onError(error: Int) { runCatching { callback.error(error) }; release() }
                    override fun onResults(results: Bundle?) { runCatching { callback.results(results ?: Bundle()) }; release() }
                    override fun onPartialResults(partialResults: Bundle?) { runCatching { callback.partialResults(partialResults ?: Bundle()) } }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                startListening(intent)
            }
        }.onFailure { release(); runCatching { callback.error(SpeechRecognizer.ERROR_CLIENT) } }
    }

    override fun onStopListening(callback: Callback) { recognizer?.stopListening() }
    override fun onCancel(callback: Callback) { release() }
    private fun release() { recognizer?.destroy(); recognizer = null }
    override fun onDestroy() { release(); super.onDestroy() }
}
