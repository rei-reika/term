package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TermVaultUiStartupTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app launches without force close and navigates all six tabs`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_host_fab").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_keychain").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("generate_key_fab").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_port_forwarding").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_tunnel_fab").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_snippets").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_snippet_fab").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_sftp").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sftp_transfers_button").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("export_vault_button"))
        composeRule.onNodeWithTag("export_vault_button").assertIsDisplayed()

        // Return to Hosts and open Local Terminal workspace
        composeRule.onNodeWithTag("nav_hosts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("launch_local_terminal_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("terminal_back_button").assertIsDisplayed()
    }
}
