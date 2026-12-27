package dev.alder

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTest {
    /** A recogniser that's busy once must not send every later search to Google's own window. */
    @Test fun aBusyRecogniserIsTriedAgain() {
        for (error in listOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS, SpeechRecognizer.ERROR_SERVER_DISCONNECTED)) assertEquals(VoiceError.NOT_NOW, voiceError(error))
        assertEquals(VoiceError.NOTHING, voiceError(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(VoiceError.NOTHING, voiceError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(VoiceError.CANNOT, voiceError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
    }
}
