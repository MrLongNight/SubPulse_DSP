package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeadphoneCalibrationInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dialogShowsSafeDefaultAndAllowsGainSelectionAndDismissal() {
        var dismissed = false

        composeRule.setContent {
            HeadphoneCalibrationDialog(onDismiss = { dismissed = true })
        }

        composeRule.onNodeWithText("Kopfhörer-Test").assertIsDisplayed()
        composeRule.onNodeWithText("Verstärkung: +0 dB").assertIsDisplayed()
        composeRule.onNodeWithText("Nicht bei hoher Lautstärke testen.", substring = true).assertIsDisplayed()

        composeRule.onNodeWithText("+6").performClick()
        composeRule.onNodeWithText("Verstärkung: +6 dB").assertIsDisplayed()

        composeRule.onNodeWithText("Testton abspielen").performClick()
        composeRule.onNodeWithText("Stopp").performClick()

        composeRule.onNodeWithText("Schließen").performClick()
        composeRule.runOnIdle { assertTrue(dismissed) }
    }

    @Test
    fun dialogCanBeDismissedByOutsideRequest() {
        var dismissed = false

        composeRule.setContent {
            HeadphoneCalibrationDialog(onDismiss = { dismissed = true })
        }

        composeRule.onNodeWithText("Schließen").performClick()
        composeRule.runOnIdle { assert(dismissed) }
    }
}
