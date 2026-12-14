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

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import org.junit.Assert.assertTrue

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
    fun `project serializer preserves rolling lyric sync configuration`() {
        val original = com.example.project.CdgProject(
            title = "Lollipop",
            lyricConfig = com.example.project.LyricDisplayConfig(
                linesPerPage = 3,
                displayMode = com.example.project.LyricDisplayMode.ROLLING_SWAP,
                rollingReplaceDelayMs = 240L,
                textAlignment = com.example.project.LyricTextAlignment.LEFT,
                wipeStyle = com.example.project.LyricWipeStyle.SYLLABLE_SNAP,
                textOutlineEnabled = true,
                textOutlineThicknessPx = 2,
                outlineColorIndex = 5,
                sungOutlineColorIndex = 1,
                textShadowEnabled = true,
                textShadowOffsetX = 3,
                textShadowOffsetY = 3
            )
        )
        val restored = com.example.project.ProjectSerializer.fromJson(
            com.example.project.ProjectSerializer.toJson(original)
        )
        assertEquals(3, restored.lyricConfig.linesPerPage)
        assertEquals(com.example.project.LyricDisplayMode.ROLLING_SWAP, restored.lyricConfig.displayMode)
        assertEquals(240L, restored.lyricConfig.rollingReplaceDelayMs)
        assertEquals(com.example.project.LyricTextAlignment.LEFT, restored.lyricConfig.textAlignment)
        assertEquals(com.example.project.LyricWipeStyle.SYLLABLE_SNAP, restored.lyricConfig.wipeStyle)
        assertEquals(true, restored.lyricConfig.textOutlineEnabled)
        assertEquals(2, restored.lyricConfig.textOutlineThicknessPx)
        assertEquals(5, restored.lyricConfig.outlineColorIndex)
        assertEquals(1, restored.lyricConfig.sungOutlineColorIndex)
        assertEquals(true, restored.lyricConfig.textShadowEnabled)
        assertEquals(3, restored.lyricConfig.textShadowOffsetX)
        assertEquals(3, restored.lyricConfig.textShadowOffsetY)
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

        composeRule.onNodeWithTag("nav_timeline").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("timeline_transport_card").assertExists()
        composeRule.onNodeWithTag("timeline_seek_slider").assertExists()
        composeRule.onNodeWithTag("timeline_jump_fwd_5s").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("timeline_auto_follow").assertExists()
        composeRule.onNodeWithTag("timeline_playhead_handle").assertExists()

        composeRule.onNodeWithTag("nav_canvas").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_scan_speed_card").assertExists()
        composeRule.onNodeWithTag("canvas_scan_speed_4x").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_scan_speed_badge").assertTextEquals("4x • Fast Visual Scan")
        composeRule.onNodeWithTag("canvas_scan_speed_slider").assertExists()
        composeRule.onNodeWithTag("commit_canvas_layer_button").performScrollTo().assertExists()
        composeRule.onNodeWithTag("canvas_bg_preset_black").performScrollTo().assertExists()
        composeRule.onNodeWithTag("canvas_bg_preset_green").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_bg_preset_blue").performScrollTo().assertExists()
        composeRule.onNodeWithTag("canvas_bg_preset_red").performScrollTo().assertExists()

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
        composeRule.onNodeWithTag("lyric_lines_2").performScrollTo().assertExists()
        composeRule.onNodeWithTag("lyric_lines_3").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_lines_4").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_lines_2").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_mode_rolling_swap").performScrollTo().assertExists()
        composeRule.onNodeWithTag("add_lyric_line_button").performScrollTo().assertExists()
        composeRule.onNodeWithTag("new_lyric_line_input").performScrollTo().performTextInput("Hello Karaoke")
        composeRule.onNodeWithTag("add_lyric_line_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tap_sync_button").performScrollTo().assertExists()
        composeRule.onNodeWithTag("lyric_bg_preset_blue").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_outline_2px").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_shadow_offset_3").performScrollTo().performClick()
        composeRule.waitForIdle()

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

    @Test
    fun `timeline lyric block slides left to lower sync timestamp and supports fine tune nudge`() {
        composeRule.waitForIdle()
        // Load demo project containing timed lyrics starting at 00:05.0
        composeRule.onNodeWithTag("new_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_load_demo_button").performClick()
        composeRule.waitForIdle()

        // Switch to Timeline tab
        composeRule.onNodeWithTag("nav_timeline").performClick()
        composeRule.waitForIdle()

        // Tap the first timed lyric block ("Lights come up on Neon Ave", starts at 00:05.00)
        val firstBlockMatcher = SemanticsMatcher("First timeline lyric block") { node ->
            val tag = node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }
            tag?.startsWith("timeline_lyric_block_") == true
        }.and(hasAnyDescendant(hasText("Lights come up on Neon Ave")))
        val firstBlock = composeRule.onNode(firstBlockMatcher, useUnmergedTree = true)
        firstBlock.assertExists()
        firstBlock.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("timeline_selected_lyric_card").assertExists()

        fun readStartMs(): Long {
            val timingText = composeRule.onNodeWithTag("timeline_selected_lyric_timing")
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .joinToString("") { it.text }
            // Format: "Sync: MM:SS.cc → MM:SS.cc (XXXXms)"
            val match = Regex("""Sync:\s*(\d+):(\d+)\.(\d{2})""").find(timingText)
                ?: error("Unexpected timing label: $timingText")
            val mins = match.groupValues[1].toLong()
            val secs = match.groupValues[2].toLong()
            val centis = match.groupValues[3].toLong()
            return mins * 60_000L + secs * 1_000L + centis * 10L
        }

        val initialStartMs = readStartMs()
        assertEquals(5000L, initialStartMs)

        // Slide the lyric block LEFT to lower its sync timestamp
        firstBlock.performTouchInput {
            swipeLeft(
                startX = centerX,
                endX = centerX - 112f,
                durationMillis = 300L
            )
        }
        composeRule.waitForIdle()

        val afterLeftSlideMs = readStartMs()
        assertTrue(
            "Expected sliding lyric block left to lower startMs below $initialStartMs, but got $afterLeftSlideMs",
            afterLeftSlideMs < initialStartMs
        )

        // Let the transient "Loaded built-in demo" snackbar dismiss so it doesn't cover the bottom bar
        composeRule.mainClock.advanceTimeBy(5000L)
        composeRule.waitForIdle()

        // Fine-tune nudge left by -0.5s via the selected lyric sync bar
        composeRule.onNodeWithTag("timeline_nudge_left_500").performScrollTo().performClick()
        composeRule.waitForIdle()

        val afterNudgeMs = readStartMs()
        assertTrue(
            "Expected -0.5s nudge to lower startMs below $afterLeftSlideMs, but got $afterNudgeMs",
            afterNudgeMs < afterLeftSlideMs
        )
    }

    @Test
    fun `timeline seek updates white playhead line and does not freeze preview playback`() {
        composeRule.waitForIdle()
        // Switch to Timeline tab (blank 30s project uses monotonic clock playback, no audio file stall)
        composeRule.onNodeWithTag("nav_timeline").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("timeline_playhead_line").assertExists()
        composeRule.onNodeWithTag("timeline_playhead_handle").assertExists()

        val initialHandleLeft = composeRule.onNodeWithTag("timeline_playhead_handle")
            .fetchSemanticsNode().boundsInRoot.left

        // Seek forward +5s on Timeline
        composeRule.onNodeWithTag("timeline_jump_fwd_5s").performClick()
        composeRule.waitForIdle()

        val afterJumpHandleLeft = composeRule.onNodeWithTag("timeline_playhead_handle")
            .fetchSemanticsNode().boundsInRoot.left
        assertTrue(
            "Expected white playhead line handle to move right after +5s seek ($initialHandleLeft -> $afterJumpHandleLeft)",
            afterJumpHandleLeft > initialHandleLeft
        )

        // Start playback and verify playhead advances smoothly while playing
        composeRule.onNodeWithTag("timeline_play_pause").performClick()
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()

        // Seek while playing should NOT freeze playback
        composeRule.onNodeWithTag("timeline_jump_back_1s").performClick()
        composeRule.waitForIdle()
        val afterSeekWhilePlaying = composeRule.onNodeWithTag("timeline_playhead_handle")
            .fetchSemanticsNode().boundsInRoot.left

        // Pause cleanly
        composeRule.onNodeWithTag("timeline_play_pause").performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Expected playhead handle to remain positioned past 0 after seek while playing ($afterSeekWhilePlaying)",
            afterSeekWhilePlaying > initialHandleLeft
        )
    }

    @Test
    fun `lyrics tab shows outline wipe preview and black to white color controls`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_lyrics").performClick()
        composeRule.waitForIdle()

        // Verify live outline preview card, interactive slide slider, presets, and Black->White outline sliders
        composeRule.onNodeWithTag("lyric_outline_preview_card").performScrollTo().assertExists()
        composeRule.onNodeWithTag("lyric_outline_preview_wipe_slider").performScrollTo().assertExists()
        composeRule.onNodeWithTag("lyric_outline_preset_black_to_white").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lyric_outline_unsung_bw_slider").performScrollTo().assertExists()
        composeRule.onNodeWithTag("lyric_outline_sung_bw_slider").performScrollTo().assertExists()
        composeRule.onNodeWithText("Text Outline (1px) • #000000 → #FFFFFF").performScrollTo().assertExists()

        composeRule.onNodeWithTag("lyric_outline_preset_white").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Text Outline (1px) • #FFFFFF → #FFFFFF").performScrollTo().assertExists()
    }

    @Test
    fun `import cdg buttons exist across workspaces and prompt when edits are unfinished`() {
        composeRule.waitForIdle()

        // 1) Timeline exposes Import CDG directly
        composeRule.onNodeWithTag("timeline_import_cdg_button").performScrollTo().assertExists()

        // 2) New Project (+) dialog also exposes Import CDG
        composeRule.onNodeWithTag("new_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_import_cdg_button").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        // 3) Export tab exposes Import CDG & Save Draft (.cdgproj)
        composeRule.onNodeWithTag("nav_export").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_import_project_card").assertExists()
        composeRule.onNodeWithTag("export_import_cdg_button").assertExists()
        composeRule.onNodeWithTag("export_save_project_button").assertExists()

        // 4) Making an edit marks project as Unsaved and prompts before importing a new CDG
        composeRule.onNodeWithTag("nav_timeline").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unsaved_edits_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("add_clear_event_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unsaved_edits_badge").assertExists()

        composeRule.onNodeWithTag("timeline_import_cdg_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unsaved_edits_import_dialog").assertExists()
        composeRule.onNodeWithTag("unsaved_dialog_save_draft").assertExists()
        composeRule.onNodeWithTag("unsaved_dialog_import_anyway").assertExists()
        composeRule.onNodeWithTag("unsaved_dialog_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("unsaved_edits_import_dialog").assertDoesNotExist()
    }

    @Test
    fun `cdg project companion caches and restores exact editable project when re-importing exported cdg`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = com.example.project.CdgProject(
            title = "Unfinished Song",
            durationMs = 8000L,
            lyricConfig = com.example.project.LyricDisplayConfig(
                titleCardEnabled = false,
                textAlignment = com.example.project.LyricTextAlignment.FIRST_LEFT_SECOND_RIGHT,
                outlineColorIndex = 5,
                sungOutlineColorIndex = 1
            ),
            lyricLines = listOf(
                com.example.lyrics.LyricLine(id = "u1", text = "So you're leavin'", startMs = 2000L, endMs = 3500L, isTimed = true),
                com.example.lyrics.LyricLine(id = "u2", text = "In the mornin'", startMs = 4000L, endMs = 5500L, isTimed = true)
            )
        )
        val compiledBytes = com.example.cdg.CdgStreamCodec.writeToBytes(
            com.example.project.CdgCompiler.compile(original, com.example.project.BitmapFont5x7Rasterizer).packets
        )
        com.example.project.CdgProjectCompanion.saveCompanion(context, compiledBytes, original)

        val restored = com.example.project.CdgProjectCompanion.findCompanion(context, compiledBytes)
        assertTrue("Expected companion project to be found by CDG SHA-256", restored != null)
        assertEquals("Unfinished Song", restored!!.title)
        assertEquals(2, restored.lyricLines.size)
        assertEquals("So you're leavin'", restored.lyricLines[0].text)
        assertEquals(com.example.project.LyricTextAlignment.FIRST_LEFT_SECOND_RIGHT, restored.lyricConfig.textAlignment)
        assertEquals(1, restored.lyricConfig.sungOutlineColorIndex)
    }
}



