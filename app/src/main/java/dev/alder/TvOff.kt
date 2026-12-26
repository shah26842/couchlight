package dev.alder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.PowerManager
import android.view.Display

/**
 * Calls [off] when the TV goes dark during playback. A TV with Android inside, or a box told to sleep over HDMI, says so
 * itself. A box that stays on while its TV goes off only loses the HDMI connection. A few TVs keep even that up, and then
 * nothing on the box can tell. [off] gets how long ago the picture went, so playback can go back to there.
 */
internal class TvOff(private val context: Context, private val main: Handler, private val off: (agoMs: Long) -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val displays = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private var watching = false

    val asleep get() = !power.isInteractive

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = off(0)
    }

    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY && displays.getDisplay(id)?.state == Display.STATE_OFF) off(0)
        }
    }

    private val unplugged = Runnable { if (!onHdmi()) off(HDMI_WAIT) }

    private val outputs = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.none { it.isSink && it.type == AudioDeviceInfo.TYPE_HDMI }) return
            // Switching the refresh rate drops the connection for a moment too.
            main.removeCallbacks(unplugged)
            main.postDelayed(unplugged, HDMI_WAIT)
        }
    }

    private fun onHdmi() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_HDMI }

    fun start() {
        if (watching) return
        watching = true
        context.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF))
        displays.registerDisplayListener(display, main)
        audio.registerAudioDeviceCallback(outputs, main)
    }

    fun stop() {
        if (!watching) return
        watching = false
        main.removeCallbacks(unplugged)
        context.unregisterReceiver(screen)
        displays.unregisterDisplayListener(display)
        audio.unregisterAudioDeviceCallback(outputs)
    }

    private companion object { const val HDMI_WAIT = 4_000L }
}
