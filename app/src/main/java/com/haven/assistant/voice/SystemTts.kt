package com.haven.assistant.voice

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Android's built-in text to voice, used to read replies aloud.
 * Call every function from the main thread. onDone also arrives on the main thread.
 */
object SystemTts {

    private val main = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ready = false

    // Text waiting for the engine to finish starting.
    private var pending: String? = null

    // The newest request. Callbacks from older ones are ignored.
    private var request = 0
    private var lastId = ""
    private var onFinished: (() -> Unit)? = null

    /** Read [text] aloud. It replaces anything being read now. */
    fun speak(context: Context, text: String, onDone: (() -> Unit)? = null) {
        stop()
        val clean = clean(text)
        if (clean.isEmpty()) {
            onDone?.invoke()
            return
        }
        onFinished = onDone
        pending = clean
        if (tts == null) create(context.applicationContext) else if (ready) play()
    }

    /** Stop reading. The onDone of the stopped text is not called. */
    fun stop() {
        request++
        pending = null
        onFinished = null
        tts?.stop()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun create(app: Context) {
        tts = TextToSpeech(app) { status ->
            // Posted so that tts is already assigned when this runs.
            main.post {
                val engine = tts ?: return@post
                if (status != TextToSpeech.SUCCESS) {
                    engine.shutdown()
                    tts = null
                    pending = null
                    finish(request)
                    return@post
                }
                val result = engine.setLanguage(Locale.getDefault())
                if (result == TextToSpeech.LANG_MISSING_DATA ||
                    result == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.setLanguage(Locale.US)
                }
                engine.setOnUtteranceProgressListener(listener)
                ready = true
                play()
            }
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) = ended(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = ended(utteranceId)

        private fun ended(utteranceId: String?) {
            main.post { if (utteranceId == lastId) finish(request) }
        }
    }

    private fun finish(id: Int) {
        if (id != request) return
        val callback = onFinished
        onFinished = null
        callback?.invoke()
    }

    private fun play() {
        val engine = tts ?: return
        val text = pending ?: return
        pending = null
        // Long replies are split, because the engine has a length limit.
        val parts = text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)
        lastId = "haven-$request-${parts.lastIndex}"
        parts.forEachIndexed { index, part ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (engine.speak(part, mode, Bundle(), "haven-$request-$index") != TextToSpeech.SUCCESS) {
                finish(request)
                return
            }
        }
    }

    /** Remove markdown, links and emoji so they are not read out. */
    private fun clean(text: String): String = text
        .replace(Regex("```[\\s\\S]*?(```|$)"), " code block. ")
        .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("https?://\\S+"), " link ")
        .replace(Regex("(?m)^\\s*(#{1,6}|>|[-*+])\\s+"), "")
        .replace(Regex("[*_`~|]"), "")
        .replace(Regex("[\\p{So}\\p{Cs}\\uFE0F\\u200D]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
}
