package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ChopLabUiRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun demoBeatZoomCutEditAndExportFlowWorksEndToEnd() {
        // 1. Welcome screen displays Load Demo Beat button
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("load_demo_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        // 2. Wait for demo track to synthesize and load into Slicer Deck
        composeRule.waitUntil(timeoutMillis = 15_000L) {
            composeRule.onAllNodesWithTag("cut_sample_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // 3. Test 4x zoom preset and one-tap 1x zoom reset pill
        composeRule.onNodeWithTag("zoom_4x").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("slicer_zoom_reset_1x").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 4. Cut a sample from the demo beat
        composeRule.onNodeWithTag("cut_sample_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // 5. Switch to Samples Bank tab and wait for cut sample card
        composeRule.onNodeWithTag("nav_tab_samples").performClick()
        try {
            composeRule.waitUntil(timeoutMillis = 8_000L) {
                composeRule.onAllNodesWithTag("edit_sample_1", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (t: Throwable) {
            throw AssertionError(
                "Timed out waiting for edit_sample_1. Semantics tree:\n" +
                    composeRule.onRoot(useUnmergedTree = true).printToString(),
                t
            )
        }
        composeRule.waitForIdle()

        // 6. Open Precision Sample Editor, nudge trim, toggle reverse, add to sequence, open Export sheet
        composeRule.onNodeWithTag("edit_sample_1").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("sample_editor_export_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("nudge_trim_in_50").performScrollTo().performClick()
        composeRule.onNodeWithTag("editor_reverse_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("sample_editor_add_sequence_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // 7. Launch Export modal sheet and confirm primary export CTA is visible
        composeRule.onNodeWithTag("sample_editor_export_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("confirm_export_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("confirm_export_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun ninePadDrumMachineLoadsKitTriggersPadsAndOpensConfigSheet() {
        composeRule.waitForIdle()

        // 1. Navigate to Pads tab
        composeRule.onNodeWithTag("nav_tab_pads").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("load_808_kit_button").fetchSemanticsNodes().isNotEmpty()
        }

        // 2. Verify all 9 pads are rendered in the 3x3 matrix
        for (i in 0..8) {
            composeRule.onNodeWithTag("drum_pad_$i").assertExists()
        }

        // 3. Load built-in 9-pad 808 Studio Kit
        composeRule.onNodeWithTag("load_808_kit_button").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) {
            composeRule.onAllNodesWithTag("clear_pads_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // 4. Trigger Kick (P7 -> index 6) and Closed Hat (P1 -> index 0) and Stop All
        composeRule.onNodeWithTag("drum_pad_6").performScrollTo().performClick()
        composeRule.onNodeWithTag("drum_pad_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("drum_stop_all_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // 5. Open Pad P1 configuration sheet via top-right gear button
        composeRule.onNodeWithTag("pad_config_0").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("pad_import_audio_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pad_import_audio_button").assertIsDisplayed()
        composeRule.onNodeWithTag("pad_choke_1").assertIsDisplayed()
    }
}
