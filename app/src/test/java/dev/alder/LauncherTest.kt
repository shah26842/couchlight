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

    @Test fun appsMovedToTheFrontComeFirstAndTheRestKeepTheirOrder() {
        assertEquals(listOf("d", "b", "a", "c"), frontFirst(listOf("a", "b", "c", "d"), listOf("d", "gone", "b")) { it })
        assertEquals(listOf("a", "b"), frontFirst(listOf("a", "b"), emptyList()) { it })
    }

    @Test fun quickSettingsPanelsAreKnownByTheirOwnNameNotTheirPackage() {
        assertTrue(Launcher.isPanelName("com.example.tv.dashboard.DashboardActivity"))
        assertTrue(Launcher.isPanelName("com.android.tv.quicksettings.QuickSettings"))
        assertFalse(Launcher.isPanelName("com.example.tv.dashboard.HomeActivity"))
    }
}
