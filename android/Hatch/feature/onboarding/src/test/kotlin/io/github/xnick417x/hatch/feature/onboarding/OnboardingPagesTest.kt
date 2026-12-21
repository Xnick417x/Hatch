package io.github.xnick417x.hatch.feature.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPagesTest {
    @Test
    fun `android 12 skips the notifications page`() {
        assertEquals(
            listOf(OnboardingPage.WELCOME, OnboardingPage.HOW_IT_WORKS, OnboardingPage.STORAGE, OnboardingPage.READY),
            onboardingPages(32),
        )
    }

    @Test
    fun `android 13 and later ask for notifications before the last page`() {
        for (sdk in listOf(33, 34, 36)) {
            val pages = onboardingPages(sdk)
            assertEquals(OnboardingPage.entries.toList(), pages)
            assertEquals(OnboardingPage.READY, pages.last())
        }
    }

    @Test
    fun `storage page needs an answer before moving on`() {
        assertFalse(canAdvance(OnboardingPage.STORAGE, storageGranted = false, storageDeferred = false))
        assertTrue(canAdvance(OnboardingPage.STORAGE, storageGranted = true, storageDeferred = false))
        assertTrue(canAdvance(OnboardingPage.STORAGE, storageGranted = false, storageDeferred = true))
    }

    @Test
    fun `other pages never block`() {
        OnboardingPage.entries.filter { it != OnboardingPage.STORAGE }.forEach { page ->
            assertTrue(page.name, canAdvance(page, storageGranted = false, storageDeferred = false))
        }
    }

    @Test
    fun `notifications count as blocked only after asking with no rationale left`() {
        // Never asked: the dialog can still appear.
        assertFalse(notificationsBlocked(granted = false, asked = false, showRationale = false))
        // Refused once: Android still shows the dialog again.
        assertFalse(notificationsBlocked(granted = false, asked = true, showRationale = true))
        // Refused for good.
        assertTrue(notificationsBlocked(granted = false, asked = true, showRationale = false))
        assertFalse(notificationsBlocked(granted = true, asked = true, showRationale = false))
    }
}
