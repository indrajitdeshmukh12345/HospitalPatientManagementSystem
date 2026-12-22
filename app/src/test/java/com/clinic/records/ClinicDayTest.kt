package com.clinic.records

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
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
import com.clinic.records.data.VisitContent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Walks through a doctor's day on a screen the size of the Galaxy Tab A7. Pictures go to app/build/screens. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], application = TestApp::class, qualifiers = "w1333dp-h800dp-land-hdpi")
class ClinicDayTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.application as TestApp

    private fun waitFor(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun tap(text: String) { waitFor(text); ui.onAllNodesWithText(text).onFirst().performClick() }
    private fun scrollTap(text: String) { waitFor(text); ui.onAllNodesWithText(text).onFirst().performScrollTo().performClick() }
    private fun type(label: String, text: String) { waitFor(label); ui.onNode(hasText(label) and hasSetTextAction()).performTextInput(text) }
    private fun pin(done: String) { "4821".forEach { ui.onNodeWithText(it.toString()).performClick() }; ui.onNodeWithText(done).performClick() }

    private fun picture(name: String) {
        ui.waitForIdle()
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setUp() {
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

    @Test fun `set up, add a patient, record, correct and repeat visits, then lock`() {
        setUp()

        type("Name or phone number", "Asha Patil")
        tap("+ New patient")
        type("Phone number (optional)", "98220 14821")
        type("Age, years", "46")
        tap("Female")
        type("Allergies", "penicillin")
        type("Ongoing conditions", "diabetes, high BP")
        picture("2-new-patient")
        tap("Save patient")

        waitFor("Allergy: penicillin")
        tap("+ New visit")
        waitFor("Asha Patil: new visit")
        scrollTap("Fever"); scrollTap("Cough")
        type("BP upper", "138"); type("BP lower", "86"); type("Temp, F", "100.8")
        scrollTap("Viral fever")
        type("Type a medicine, then tap the right one", "para")
        waitFor("Paracetamol 650 mg")
        picture("3-visit-medicine-search")
        scrollTap("Paracetamol 500 mg")
        waitFor("Still to fill in: how often, days")
        scrollTap("3 times a day")
        ui.onAllNodesWithText("5 days").onFirst().performScrollTo().performClick()
        picture("4-visit")

        // Locking half way must keep what was written.
        ui.runOnUiThread { androidx.lifecycle.ViewModelProvider(ui.activity)[com.clinic.records.ui.AppViewModel::class.java].lock() }
        waitFor("Enter your PIN")
        picture("5-lock")
        pin("Unlock")
        waitFor("Asha Patil: new visit")
        val draft = runBlocking { app.repository.dao.draft(1, 0) }!!
        assertEquals("Fever, Cough", VisitContent.fromJson(draft.contentJson).complaint)

        tap("Check and save")
        waitFor("Nothing is saved")
        picture("6-check")
        tap("Save visit")
        waitFor("Paracetamol 500 mg, 3 times a day, 5 days")

        tap("Correct")
        waitFor("correct visit")
        type("Notes and advice", "Drink plenty of water")
        tap("Check and save"); tap("Save visit")
        waitFor("Corrected once")
        tap("Corrected once")
        waitFor("replaced")
        picture("7-history")

        tap("+ New visit")
        waitFor("new visit")
        scrollTap("Repeat last")
        waitFor("From the last prescription")
        scrollTap("Cold")
        tap("Check and save")
        waitFor("Confirm or remove it")
        ui.onNodeWithText("Save visit").assertIsNotEnabled()
        picture("8-check-blocked")
        tap("Change something"); scrollTap("Confirm"); tap("Check and save")
        waitFor("Nothing is saved")
        ui.onNodeWithText("Save visit").assertIsEnabled()
        tap("Back"); waitFor("new visit")
        tap("Discard"); waitFor("Discard what you wrote?"); tap("Keep")
        tap("Back"); waitFor("Edit patient"); tap("Back")

        waitFor("Unfinished visits")
        picture("9-home")
        type("Name or phone number", "4821")
        waitFor("F, 46, phone ending 4821")
        tap("Settings"); waitFor("Automatic backup to Google Drive")
        picture("10-settings-backup")
        tap("Medicines"); waitFor("only a sample"); waitFor("Aceclofenac")
        picture("11-settings-medicines")

        val visits = runBlocking { app.repository.dao.visits(1).first() }
        assertEquals(1, visits.size)
        assertTrue(app.backupState.status.value.hasNewRecords)
    }
}
