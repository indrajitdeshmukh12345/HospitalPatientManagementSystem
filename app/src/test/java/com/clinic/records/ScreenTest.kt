package com.clinic.records

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Helpers for walking through the app on a screen the size of the Galaxy Tab A7. Pictures go to app/build/screens. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], application = TestApp::class, qualifiers = "w1333dp-h800dp-land-hdpi")
abstract class ScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    protected val app get() = ui.activity.application as TestApp

    protected fun waitFor(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    protected fun tap(text: String) { waitFor(text); ui.onAllNodesWithText(text).onFirst().performClick() }
    protected fun scrollTap(text: String) { waitFor(text); ui.onAllNodesWithText(text).onFirst().performScrollTo().performClick() }
    protected fun type(label: String, text: String) { waitFor(label); ui.onNode(hasText(label) and hasSetTextAction()).performTextInput(text) }
    protected fun pin(done: String) { "4821".forEach { ui.onNodeWithText(it.toString()).performClick() }; ui.onNodeWithText(done).performClick() }

    protected fun picture(name: String) {
        ui.waitForIdle()
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun setUp() {
        tap("Start with no patients")
        waitFor("Write down the recovery key")
        val key = androidx.lifecycle.ViewModelProvider(ui.activity)[com.clinic.records.ui.AppViewModel::class.java].newKey!!.text
        ui.onNodeWithText("I have written it down").assertIsNotEnabled()
        type("Type the last group from your paper", key.takeLast(4))
        picture("1-recovery-key")
        tap("I have written it down")
        waitFor("Choose a PIN"); pin("Next")
        waitFor("Type the PIN again"); pin("Set PIN")
        waitFor("No patients yet")
    }
}
