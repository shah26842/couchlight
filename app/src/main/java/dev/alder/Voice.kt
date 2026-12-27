package dev.alder

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** What an error of the TV's recogniser means: nothing was heard, it wasn't ready just now, or it can't listen for this app. */
internal enum class VoiceError { NOTHING, NOT_NOW, CANNOT }

internal fun voiceError(error: Int) = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NETWORK,
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> VoiceError.NOTHING
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> VoiceError.CANNOT
    else -> VoiceError.NOT_NOW // busy with the last search, the microphone in use, the service restarting
}

/** The recogniser's loudness (about -2 to 10 dB) as 0 to 1. */
internal fun voiceLevel(db: Float) = ((db + 2f) / 12f).coerceIn(0f, 1f)

/**
 * Listens on the search page itself, with the TV's own speech recogniser: the words show as they're said. One that isn't
 * ready is tried again before it counts as unavailable.
 */
internal class Voice(private val context: Context, private val to: Listener) {
    interface Listener {
        /** The recogniser is listening: this TV can do it on the page. */
        fun onListening()
        fun onLevel(level: Float)
        fun onWords(words: String)
        fun onSaid(words: String)
        fun onNothing()
        fun onUnavailable()
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var words = ""
    private var tries = 0

    fun start() {
        tries = 0
        begin()
    }

    private fun begin() {
        stop()
        words = ""
        tries++
        val made = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return to.onUnavailable()
        recognizer = made
        // Destroying a recogniser doesn't take back the calls already on their way.
        fun end(then: () -> Unit) { if (recognizer === made) { stop(); then() } }
        fun notNow() = end { if (tries < TRIES) main.postDelayed(::begin, AGAIN * tries) else to.onUnavailable() }
        fun orNothing() = end { if (words.isEmpty()) to.onNothing() else to.onSaid(words) }
        fun wait(ms: Long, then: () -> Unit) {
            main.removeCallbacksAndMessages(null)
            main.postDelayed(then, ms)
        }
        made.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (recognizer !== made) return
                wait(LONGEST) { orNothing() }
                to.onListening()
            }
            override fun onRmsChanged(rmsdB: Float) { if (recognizer === made) to.onLevel(voiceLevel(rmsdB)) }
            override fun onPartialResults(partial: Bundle?) {
                val heard = first(partial)
                if (recognizer !== made || heard.isEmpty()) return
                words = heard
                to.onWords(heard)
            }
            override fun onEndOfSpeech() { if (recognizer === made) wait(ANSWER) { orNothing() } }
            override fun onResults(results: Bundle?) {
                first(results).takeIf { it.isNotEmpty() }?.let { words = it }
                orNothing()
            }
            override fun onError(error: Int) = when (if (words.isEmpty()) voiceError(error) else VoiceError.NOTHING) {
                VoiceError.NOTHING -> orNothing()
                VoiceError.NOT_NOW -> notNow()
                VoiceError.CANNOT -> end { to.onUnavailable() }
            }
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        wait(START) { notNow() }
        runCatching {
            made.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName))
        }.onFailure { notNow() }
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        val old = recognizer ?: return
        recognizer = null
        runCatching { old.destroy() }
    }

    private fun first(results: Bundle?) =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    private companion object {
        const val TRIES = 3
        const val AGAIN = 400L
        const val START = 4_000L // ms until the recogniser must be listening
        const val LONGEST = 20_000L
        const val ANSWER = 8_000L // after the last word
    }
}
