package com.haven.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Android's built-in voice to text. It stops by itself when the user stops speaking.
 * Call every function from the main thread. Callbacks also arrive on the main thread.
 * Uses the on-device recogniser first and the phone's default one if that cannot work.
 */
object SystemStt {

    private var recognizer: SpeechRecognizer? = null

    // Callbacks from an old or cancelled session are ignored.
    private var session = 0

    fun isAvailable(context: Context): Boolean =
        SpeechRecognizer.isRecognitionAvailable(context) ||
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun isListening(): Boolean = recognizer != null

    /**
     * [language] is the app's speech language code, such as "en", "hi" or "auto".
     * Exactly one of [onResult] or [onError] is called, unless [cancel] is used.
     */
    fun start(
        context: Context,
        language: String,
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        cancel()
        val app = context.applicationContext
        if (!isAvailable(app)) {
            onError("No speech service on this phone.")
            return
        }
        listen(
            app, language, SpeechRecognizer.isOnDeviceRecognitionAvailable(app),
            onPartial, onResult, onError
        )
    }

    /** Stop recording now. The result still arrives through onResult or onError. */
    fun stop() {
        recognizer?.stopListening()
    }

    /** Drop the session. No callback is called. */
    fun cancel() {
        session++
        release()
    }

    private fun release() {
        val old = recognizer ?: return
        recognizer = null
        runCatching { old.cancel() }
        runCatching { old.destroy() }
    }

    private fun listen(
        app: Context,
        language: String,
        onDevice: Boolean,
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val id = ++session
        val created = runCatching {
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
            else SpeechRecognizer.createSpeechRecognizer(app)
        }.getOrNull()
        if (created == null) {
            onError("Could not start voice input.")
            return
        }
        recognizer = created

        created.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                if (id != session) return
                val text = firstText(results)
                release()
                if (text.isEmpty()) onError("I did not hear anything.") else onResult(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (id != session) return
                val text = firstText(partialResults)
                if (text.isNotEmpty()) onPartial(text)
            }

            override fun onError(error: Int) {
                if (id != session) return
                release()
                // The offline model may be missing: try the normal recogniser once.
                if (onDevice && canRetry(error) &&
                    SpeechRecognizer.isRecognitionAvailable(app)
                ) {
                    listen(app, language, false, onPartial, onResult, onError)
                } else {
                    onError(message(error))
                }
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        runCatching { created.startListening(request(language)) }
            .onFailure {
                release()
                onError("Could not start voice input.")
            }
    }

    private fun request(language: String): Intent {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

        val code = language.trim().lowercase(Locale.US)
        if (code.isNotEmpty() && code != "auto") {
            // Keep the phone's accent, for example en-IN for "en".
            val phone = Locale.getDefault()
            val tag = if (phone.language == code) phone.toLanguageTag() else code
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        }
        return intent
    }

    private fun firstText(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()

    private fun canRetry(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
            error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
            error == SpeechRecognizer.ERROR_CLIENT

    private fun message(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I did not hear anything."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
        SpeechRecognizer.ERROR_AUDIO -> "Microphone error."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice input needs internet, or an offline language."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice input is busy. Try again."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "This speech language is not installed."
        else -> "Voice input failed (error $error)."
    }
}
