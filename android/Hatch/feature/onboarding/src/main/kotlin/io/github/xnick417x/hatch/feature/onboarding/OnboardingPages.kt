package io.github.xnick417x.hatch.feature.onboarding

// The steps of the first-run introduction, in the order they are shown.
enum class OnboardingPage { WELCOME, HOW_IT_WORKS, STORAGE, NOTIFICATIONS, READY }

// Android 13 first asks before posting notifications.
internal const val NOTIFICATION_PERMISSION_SDK = 33

// Pages per device; before 13 notifications need no page.
fun onboardingPages(sdkInt: Int): List<OnboardingPage> =
    OnboardingPage.entries.filter { it != OnboardingPage.NOTIFICATIONS || sdkInt >= NOTIFICATION_PERMISSION_SDK }

// The archive kinds the welcome page lists.
enum class FormatLabel { ZIP, SEVEN_ZIP, RAR, TAR, TAR_GZ, TAR_XZ, SPLIT }

// Storage access needs an answer: allow, or "Not now".
fun canAdvance(page: OnboardingPage, storageGranted: Boolean, storageDeferred: Boolean): Boolean =
    page != OnboardingPage.STORAGE || storageGranted || storageDeferred

// No rationale after asking means refused for good.
fun notificationsBlocked(granted: Boolean, asked: Boolean, showRationale: Boolean): Boolean =
    !granted && asked && !showRationale
