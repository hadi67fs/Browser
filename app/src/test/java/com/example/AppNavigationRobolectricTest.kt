package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppNavigationRobolectricTest {

  @get:Rule
  val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `navigates across all 6 primary screens and imports proxies via UI`() {
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dashboard_screen").assertIsDisplayed()

    // Navigate to Proxies and test bulk import
    composeTestRule.onNodeWithTag("nav_proxies").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("proxies_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("proxy_bulk_input")
      .performTextInput("http://192.0.2.10:8080\nsocks5://192.0.2.11:1080")
    composeTestRule.onNodeWithTag("proxy_import_button").performClick()
    composeTestRule.waitForIdle()

    // Navigate to Device Profiles
    composeTestRule.onNodeWithTag("nav_profiles").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("profiles_screen").assertIsDisplayed()

    // Navigate to Browser Sessions
    composeTestRule.onNodeWithTag("nav_sessions").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sessions_screen").assertIsDisplayed()

    // Navigate to Website Testing
    composeTestRule.onNodeWithTag("nav_testing").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("testing_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("website_randomize_profile_switch").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("website_dwell_preset_30").performScrollTo().performClick()
    composeTestRule.waitForIdle()

    // Navigate to Settings and toggle Dark theme
    composeTestRule.onNodeWithTag("nav_settings").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_theme_dark").performClick()
    composeTestRule.waitForIdle()
  }
}
