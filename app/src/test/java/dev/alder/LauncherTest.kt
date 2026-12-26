package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
