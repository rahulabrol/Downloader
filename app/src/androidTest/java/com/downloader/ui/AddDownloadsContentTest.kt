package com.downloader.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.downloader.core.download.LinkExtractor
import com.downloader.core.download.model.Destination
import com.downloader.ui.add.AddDownloadsContent
import com.downloader.ui.add.AddDownloadsLogic
import com.downloader.ui.add.AddDownloadsState
import com.downloader.ui.theme.DownloaderTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Add sheet's form, driven by a small local state holder in place of the ViewModel. */
@RunWith(AndroidJUnit4::class)
class AddDownloadsContentTest {

    @get:Rule val compose = createComposeRule()

    private var submitted = 0
    private var picked = 0

    private fun show(start: AddDownloadsState = AddDownloadsState()) {
        compose.setContent {
            var state by remember { mutableStateOf(start) }
            DownloaderTheme(dynamicColor = false) {
                AddDownloadsContent(
                    state = state,
                    onTextChange = { text ->
                        val links = LinkExtractor.extract(text)
                        state = state.copy(text = text, links = links, batchName = AddDownloadsLogic.suggestedBatchName(links))
                    },
                    onPaste = {},
                    onBatchNameChange = { state = state.copy(batchName = it) },
                    onFileNameChange = { state = state.copy(fileName = it) },
                    onDestinationChange = { state = state.copy(destination = it) },
                    onPickFolder = { picked++ },
                    onWifiOnlyChange = { state = state.copy(wifiOnly = it) },
                    onCancel = {},
                    onSubmit = { submitted++ },
                )
            }
        }
    }

    @Test fun downloadIsDisabledUntilThereIsALink() {
        show()
        compose.onNodeWithTag("submit_button").assertIsNotEnabled()
        compose.onNodeWithTag("links_field").performTextInput("see https://example.org/a.pdf")
        compose.onNodeWithText("1 link found").assertIsDisplayed()
        compose.onNodeWithText("File name (optional)").assertIsDisplayed()
        compose.onNodeWithTag("submit_button").assertIsEnabled().performClick()
        assertEquals(1, submitted)
    }

    @Test fun severalLinksBecomeANamedBatch() {
        show()
        compose.onNodeWithTag("links_field").performTextInput("https://example.org/a.pdf\nhttps://example.org/b.zip")
        compose.onNodeWithText("2 links found · downloads as one batch").assertIsDisplayed()
        compose.onNodeWithText("2 files from example.org").assertIsDisplayed()
        compose.onNodeWithText("Download 2 files").assertIsDisplayed()
    }

    @Test fun folderOptionOpensThePicker() {
        show()
        compose.onNodeWithText("Folder").performClick()
        assertEquals(1, picked)
        compose.onNodeWithText("App").performClick()
        compose.onNodeWithText("App storage only (removed with the app)").assertIsDisplayed()
    }

    @Test fun wifiOnlyFromSettingsIsShownAndLocked() {
        show(AddDownloadsState(wifiOnly = true, wifiOnlyEverywhere = true, destination = Destination.Downloads))
        compose.onNodeWithText("On for all downloads in Settings").assertIsDisplayed()
    }
}
