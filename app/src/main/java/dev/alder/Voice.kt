package dev.alder

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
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
 *
 * From Android 13 the app opens the microphone and passes on what it hears. Google's recogniser plays a tone when it opens
 * the microphone itself, and what's said before it's ready is lost. It still does that where the app can't have the sound.
 */
internal class Voice(private val context: Context, private val to: Listener) {
    interface Listener {
        /** The recogniser works: this TV can do it on the page. */
        fun onReady()
        /** The microphone has to be opened once more. */
        fun onWaking()
        /** The microphone is on: what's said from now on is heard. */
        fun onLive()
        fun onLevel(level: Float)
        fun onWords(words: String)
        fun onSaid(words: String)
        fun onNothing()
        fun onUnavailable()
    }

    private val main = Handler(Looper.getMainLooper())
    private val store = context.getSharedPreferences("search", Context.MODE_PRIVATE)
    private var recognizer: SpeechRecognizer? = null
    private var microphone: Microphone? = null
    private var passes: ParcelFileDescriptor? = null // where the recogniser reads the sound
    private var theirs = false // the recogniser opens the microphone, this time
    private var doubt = false // passing on the sound didn't work
    private var words = ""
    private var tries = 0
    private var live = false

    fun start() {
        stop()
        tries = 0
        live = false
        theirs = Build.VERSION.SDK_INT < 33 || doubt || store.getInt("theirMic", 0) >= SURE
        if (!theirs) microphone = Microphone(::goesLive, onFailed = { if (!theirs) { lets(); begin() } }).also { it.start() }
        begin()
    }

    /** From here on the recogniser opens the microphone itself. */
    private fun lets() {
        theirs = true
        doubt = true
        live = false
        microphone?.stop()
        microphone = null
        to.onWaking()
    }

    /** Which of the two ways hears something is kept: one that failed twice, while the other one worked, isn't tried again. */
    private fun works() {
        if (Build.VERSION.SDK_INT < 33 || theirs && !doubt) return
        store.edit().putInt("theirMic", if (theirs) store.getInt("theirMic", 0) + 1 else 0).apply()
        doubt = false
    }

    private fun goesLive() { if (!live) { live = true; to.onLive() } }

    private fun begin() {
        leave()
        words = ""
        tries++
        val made = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return end(to::onUnavailable)
        recognizer = made
        // Destroying a recogniser doesn't take back the calls already on their way.
        fun ends(then: () -> Unit) { if (recognizer === made) end(then) }
        fun notNow(busy: Boolean = false) {
            if (recognizer !== made) return
            if (tries >= TRIES) return end(to::onUnavailable)
            if (!busy && !theirs) lets() // it may not take the sound from here
            leave()
            main.postDelayed(::begin, AGAIN * tries)
        }
        fun orNothing() {
            if (recognizer !== made) return
            if (words.isNotEmpty()) works() else if (microphone?.silent == true) doubt = true
            end { if (words.isEmpty()) to.onNothing() else to.onSaid(words) }
        }
        fun wait(ms: Long, then: () -> Unit) {
            main.removeCallbacksAndMessages(null)
            main.postDelayed(then, ms)
        }
        var quiet = Float.NaN
        made.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (recognizer !== made) return
                wait(LONGEST) { orNothing() }
                to.onReady()
                if (theirs) main.postDelayed(::goesLive, SOUNDLESS)
            }
            override fun onRmsChanged(rmsdB: Float) {
                if (recognizer !== made) return
                // The same number again and again is no sound yet.
                if (theirs && !quiet.isNaN() && rmsdB != quiet) goesLive()
                quiet = rmsdB
                to.onLevel(voiceLevel(rmsdB))
            }
            override fun onPartialResults(partial: Bundle?) {
                val heard = first(partial)
                if (recognizer !== made || heard.isEmpty()) return
                words = heard
                goesLive()
                to.onWords(heard)
            }
            override fun onEndOfSpeech() { if (recognizer === made) { microphone?.stop(); wait(ANSWER) { orNothing() } } }
            override fun onResults(results: Bundle?) {
                first(results).takeIf { it.isNotEmpty() }?.let { words = it }
                orNothing()
            }
            override fun onError(error: Int) = when (if (words.isEmpty()) voiceError(error) else VoiceError.NOTHING) {
                VoiceError.NOTHING -> orNothing()
                VoiceError.NOT_NOW -> notNow(busy = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
                VoiceError.CANNOT -> ends(to::onUnavailable)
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
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                .apply { microphone?.let { if (Build.VERSION.SDK_INT >= 33) take(it) } })
        }.onFailure { notNow() }
    }

    @android.annotation.TargetApi(33)
    private fun Intent.take(from: Microphone) {
        val (read, write) = ParcelFileDescriptor.createPipe()
        passes = read
        from.passTo(write)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Microphone.RATE)
    }

    fun stop() {
        leave()
        microphone?.stop()
        microphone = null
    }

    private fun end(then: () -> Unit) { stop(); then() }

    /** Lets go of the recogniser. The microphone stays on for the next try. */
    private fun leave() {
        main.removeCallbacksAndMessages(null)
        recognizer?.let { old -> recognizer = null; runCatching { old.destroy() } }
        passes?.let { passes = null; runCatching { it.close() } }
    }

    private fun first(results: Bundle?) =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    private companion object {
        const val TRIES = 3
        const val AGAIN = 400L
        const val START = 4_000L // ms until the recogniser must be listening
        const val LONGEST = 20_000L
        const val ANSWER = 8_000L // after the last word
        const val SURE = 2
        const val SOUNDLESS = 1_000L // a recogniser that doesn't say how loud it is counts as listening after this
    }
}
