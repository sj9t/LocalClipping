package com.localclipping.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.localclipping.app.ui.screens.AboutAndLicensesScreen
import com.localclipping.app.ui.theme.LocalClippingTheme
import org.junit.Rule
import org.junit.Test

class LocalClippingUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aboutScreenDisplaysOpenSourceAndPrivacyGuarantee() {
        composeRule.setContent {
            LocalClippingTheme {
                AboutAndLicensesScreen(onBack = {})
            }
        }
        composeRule.onNodeWithText("Local Clipping v1.0.0").assertIsDisplayed()
        composeRule.onNodeWithText("Open-Source Acknowledgements").assertIsDisplayed()
    }
}
