package io.github.xnick417x.hatch.feature.onboarding

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnboardingContentTest {
    @get:Rule
    val rule = createComposeRule()

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private var finished = 0
    private var deferred by mutableStateOf(false)

    private fun show(storageGranted: Boolean = false, engine: Boolean = true, fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MaterialTheme {
                    OnboardingContent(
                        state = OnboardingUiState(
                            pages = onboardingPages(34),
                            formats = FormatLabel.entries,
                            engineAvailable = engine,
                            storageDeferred = deferred,
                        ),
                        access = AccessUi(storageGranted = storageGranted, notificationsGranted = false, notificationsBlocked = false),
                        onAllowStorage = {},
                        onDeferStorage = { deferred = true },
                        onAllowNotifications = {},
                        onOpenNotificationSettings = {},
                        onFinish = { finished++ },
                    )
                }
            }
        }
    }

    private fun next() = rule.onNodeWithText(text(R.string.onboarding_next)).performClick()

    @Test
    fun `storage page waits for an answer, then the last page starts the app`() {
        show()
        rule.onNodeWithText(text(R.string.onboarding_welcome_title)).assertIsDisplayed()
        next()
        rule.onNodeWithText(text(R.string.onboarding_how_title)).assertIsDisplayed()
        next()
        rule.onNodeWithText(text(R.string.onboarding_storage_title)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_next)).assertIsNotEnabled()

        rule.onNodeWithText(text(R.string.onboarding_storage_not_now)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.onboarding_storage_deferred_title)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_next)).assertIsEnabled()

        next()
        rule.onNodeWithText(text(R.string.onboarding_notifications_title)).assertIsDisplayed()
        next()
        rule.onNodeWithText(text(R.string.onboarding_ready_title)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_skip)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.onboarding_start)).performClick()
        assertEquals(1, finished)
    }

    @Test
    fun `granted storage shows the check and lets the person on`() {
        show(storageGranted = true)
        next()
        next()
        rule.onNodeWithText(text(R.string.onboarding_storage_granted)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_next)).assertIsEnabled()
    }

    @Test
    fun `skip finishes from the first page`() {
        show()
        rule.onNodeWithText(text(R.string.onboarding_skip)).performClick()
        assertEquals(1, finished)
    }

    @Test
    fun `a missing engine is explained on the welcome page`() {
        show(engine = false)
        rule.onNodeWithText(text(R.string.onboarding_engine_missing_title)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_welcome_formats)).assertDoesNotExist()
        assertEquals(0, finished)
    }

    @Test
    fun `nothing is out of reach at twice the font size`() {
        show(fontScale = 2f)
        next()
        next()
        rule.onNodeWithText(text(R.string.onboarding_back)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_next)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.onboarding_storage_not_now)).performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText(text(R.string.onboarding_storage_deferred_body)).performScrollTo().assertIsDisplayed()
        next()
        next()
        rule.onNodeWithText(text(R.string.onboarding_start)).assertIsDisplayed()
    }
}
