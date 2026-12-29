package dev.alder

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import kotlin.concurrent.thread

/** What the microphone gave so far. The remote's own takes a moment to come on, and until then there may be only zeros: those are left out. */
internal class Heard(private val patience: Int) {
    private var sound = ByteArray(1 shl 16)
    var size = 0
        private set
    private var zeros = 0

    /** Only zeros came so far. */
    var silent = true
        private set

    /** Whether it's on: something was heard, or it has been still for so long ([patience], in bytes) that it's just a quiet room. */
    val live get() = !silent || zeros >= patience

    fun add(piece: ByteArray, count: Int) {
        if (silent && (0 until count).any { piece[it] != 0.toByte() }) silent = false
        if (silent) zeros += count
        if (!live) return
        if (size + count > sound.size) sound = sound.copyOf(maxOf(sound.size * 2, size + count))
        piece.copyInto(sound, size, 0, count)
        size += count
    }

    fun from(at: Int): ByteArray = sound.copyOfRange(at, size)
}

/** The microphone, opened by the app. All it hears is there for [passTo] from the start, also if the recogniser is ready later or has to be asked twice. */
internal class Microphone(private val onLive: () -> Unit, private val onFailed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    private val heard = Heard(PATIENCE_MS * RATE / 1000 * 2)
    private var open = true

    /** Nothing but zeros came from it. */
    val silent get() = synchronized(lock) { heard.silent }

    fun start() { thread(name = "microphone") { if (!listen()) main.post { if (open) onFailed() } } }

    /** Off the main thread, for as long as it's open. False if it doesn't open at all. */
    @SuppressLint("MissingPermission") // Search asks for it before
    private fun listen(): Boolean {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return false
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, RATE))
        }.getOrNull() ?: return false
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) return false
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return false
            val piece = ByteArray(RATE / 1000 * 2 * PIECE_MS)
            var said = false
            while (synchronized(lock) { open }) {
                val count = record.read(piece, 0, piece.size)
                if (count < 0) return false
                val live = synchronized(lock) { heard.add(piece, count); lock.notifyAll(); heard.live }
                if (live && !said) { said = true; main.post { if (open) onLive() } }
            }
            return true
        } catch (e: IllegalStateException) {
            return false
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }

    /** Everything heard so far goes to [out], and all that follows. */
    fun passTo(out: ParcelFileDescriptor) {
        thread(name = "microphone to recogniser") {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(out).use { to ->
                    var at = 0
                    while (true) {
                        val piece = synchronized(lock) {
                            while (open && heard.size == at) lock.wait()
                            if (heard.size == at) return@runCatching
                            heard.from(at)
                        }
                        to.write(piece)
                        at += piece.size
                    }
                }
            } // the recogniser has let go of it
        }
    }

    fun stop() { synchronized(lock) { open = false; lock.notifyAll() } }

    companion object {
        const val RATE = 16_000
        private const val PIECE_MS = 40
        private const val PATIENCE_MS = 2_500
    }
}
