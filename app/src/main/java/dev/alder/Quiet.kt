package dev.alder

/**
 * While a video plays, the connection is the video's. What's watched is kept on the TV, and goes to Stremio and the viewer's
 * own database when the video is paused or left. Background work that was still going on when it started waits here.
 */
internal object Quiet {
    private val lock = Object()
    @Volatile var on = false
        private set

    fun begin() = synchronized(lock) { on = true }

    fun end() = synchronized(lock) { on = false; lock.notifyAll() }

    /** Before each piece of such work: waits while a video plays. Only on a thread of that work's own. */
    fun rest() = synchronized(lock) { while (on) lock.wait() }
}
