package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("CD+G Editor Studio", appName)
    }

    @Test
    fun `studio launches blank without message card and supports demo load new blank and tab switches`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cdg_monitor_canvas").assertExists()
        composeRule.onNodeWithTag("play_pause_button").assertExists()
        composeRule.onNodeWithText("Untitled Project").assertExists()
        composeRule.onNodeWithTag("blank_project_quickstart_card").assertDoesNotExist()
        composeRule.onNodeWithText("Blank CD+G Workspace").assertDoesNotExist()

        // Load demo on demand via + dialog, then reset back to blank
        composeRule.onNodeWithTag("new_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_load_demo_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Neon Midnight").assertExists()

        composeRule.onNodeWithTag("new_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_new_blank_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Untitled Project").assertExists()
        composeRule.onNodeWithTag("blank_project_quickstart_card").assertDoesNotExist()

        composeRule.onNodeWithTag("nav_canvas").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("commit_canvas_layer_button").assertExists()

        // Verify expandable custom scan speed controls in transport deck
        composeRule.onNodeWithTag("scan_speed_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("scan_speed_4x").assertExists()
        composeRule.onNodeWithTag("scan_speed_custom").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("scan_speed_custom_slider").assertExists()
        composeRule.onNodeWithTag("scan_speed_toggle_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_lyrics").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_lyric_line_button").performScrollTo().assertExists()
        composeRule.onNodeWithTag("new_lyric_line_input").performScrollTo().performTextInput("Hello Karaoke")
        composeRule.onNodeWithTag("add_lyric_line_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tap_sync_button").performScrollTo().assertExists()

        composeRule.onNodeWithTag("nav_tools").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("launch_stage_mode_button").assertExists()

        composeRule.onNodeWithTag("nav_export").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_mp4_button").assertExists()
        composeRule.onNodeWithTag("mp4_aspect_16_9").assertExists()
        composeRule.onNodeWithTag("mp4_aspect_4_3").assertExists()
        composeRule.onNodeWithTag("mp4_res_480p").assertExists()
        composeRule.onNodeWithTag("mp4_res_720p").assertExists()
        composeRule.onNodeWithTag("mp4_res_1080p").assertExists()
        composeRule.onNodeWithTag("mp4_fps_29_97").assertExists()
        composeRule.onNodeWithTag("mp4_fps_59_94").assertExists()

        composeRule.onNodeWithTag("mp4_res_720p").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp4_fps_59_94").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp4_output_summary")
            .assertTextEquals("Output: 1280×720 (720p 16:9) • 59.94 fps • H.264/AAC")

        composeRule.onNodeWithTag("mp4_aspect_4_3").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp4_output_summary")
            .assertTextEquals("Output: 960×720 (720p 4:3) • 59.94 fps • H.264/AAC")

        composeRule.onNodeWithTag("mp4_fps_custom").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp4_custom_fps_input").performScrollTo().assertExists()
    }
}
