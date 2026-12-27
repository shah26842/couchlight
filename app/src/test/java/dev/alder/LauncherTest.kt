package dev.alder

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherTest {
    @Test fun givesUpComingBackWhenItKeepsFailing() {
        val returns = Returns(most = 3, windowMs = 1_000)
        assertTrue(returns.allow(0))
        assertTrue(returns.allow(100))
        assertTrue(returns.allow(200))
        assertFalse(returns.allow(300))
        assertTrue(returns.allow(1_050)) // the first one is long enough ago
        assertFalse(returns.allow(1_060))
    }

    @Test fun appsKeepTheViewersOrderAndNewOnesComeAfter() {
        assertEquals(listOf("d", "b", "a", "c"), inOrder(listOf("a", "b", "c", "d"), listOf("d", "gone", "b")) { it })
        assertEquals(listOf("a", "b"), inOrder(listOf("a", "b"), emptyList()) { it })
    }

    @Test fun theSetupWizardIsNoHomeScreen() {
        assertTrue(isSetup("com.google.android.tungsten.setupwraith"))
        assertTrue(isSetup("com.google.android.setupwizard"))
        assertFalse(isSetup("com.google.android.apps.tv.launcherx"))
    }

    @Test fun aButtonForSearchIsKeptAndFoundAgain() {
        val assist = RemoteKey.of(KeyEvent.KEYCODE_ASSIST, 583)
        assertEquals(assist, RemoteKey.parse(assist.toString()))
        assertEquals(assist, RemoteKey.of(KeyEvent.KEYCODE_ASSIST, 217)) // the same button on another remote
        val nameless = RemoteKey.of(KeyEvent.KEYCODE_UNKNOWN, 700)
        assertEquals(nameless, RemoteKey.parse(nameless.toString()))
        assertNotEquals(nameless, RemoteKey.of(KeyEvent.KEYCODE_UNKNOWN, 701))
        assertNull(RemoteKey.parse(""))
    }

    @Test fun theButtonsThatTheTvNeedsStayFree() {
        for (code in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) assertFalse("$code", RemoteKey.isFree(code, 0))
        assertFalse(RemoteKey.isFree(KeyEvent.KEYCODE_5, '5'.code))
        for (code in listOf(KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_BUTTON_3,
            KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_UNKNOWN)) assertTrue("$code", RemoteKey.isFree(code, 0))
    }
}
