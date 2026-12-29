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

    /** Until the remote's microphone is on, zeros come from it: "Listening" waits for the first sound. */
    @Test fun itListensOnceTheMicrophoneIsOn() {
        val heard = Heard(patience = 100)
        heard.add(ByteArray(40), 40)
        assertEquals(false, heard.live)
        assertEquals("nothing to pass on yet", 0, heard.size)
        heard.add(byteArrayOf(0, 0, 3, 1), 4)
        assertEquals(true, heard.live)
        assertEquals(listOf<Byte>(0, 0, 3, 1), heard.from(0).toList())
        heard.add(ByteArray(40), 40)
        assertEquals("a pause between words is part of it", 44, heard.size)
        assertEquals(false, heard.silent)
    }

    @Test fun aSilentRoomDoesNotKeepItWaiting() {
        val heard = Heard(patience = 100)
        repeat(2) { heard.add(ByteArray(40), 40) }
        assertEquals(false, heard.live)
        heard.add(ByteArray(40), 40)
        assertEquals(true, heard.live)
        assertEquals("but nothing was heard", true, heard.silent)
    }

    @Test fun nothingOfALongSentenceIsLost() {
        val heard = Heard(patience = 0)
        repeat(100) { heard.add(ByteArray(1280) { i -> (i + it).toByte() }, 1280) }
        assertEquals(128_000, heard.size)
        assertEquals(99.toByte(), heard.from(99 * 1280)[0])
    }
}
