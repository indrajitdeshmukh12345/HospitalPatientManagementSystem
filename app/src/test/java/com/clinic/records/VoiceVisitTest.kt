package com.clinic.records

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.clinic.records.data.VisitContent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceVisitTest : ScreenTest() {
    private fun speak(nth: Int, text: String) {
        app.answer = { _, _ -> text }
        ui.onAllNodesWithText("Speak")[nth].performScrollTo().performClick()
        waitFor("Stop, 1 s")
        ui.onNodeWithText("Check and save").assertIsNotEnabled()
        ui.onNodeWithText("Stop, 1 s").performClick()
    }

    @Test fun `speak a visit, recover from failures, and still confirm by hand`() {
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        setUp()
        tap("+ New patient")
        type("Name", "Asha Patil"); type("Age, years", "46"); tap("Female")
        tap("Save patient"); tap("+ New visit"); waitFor("Asha Patil: new visit")

        ui.onAllNodesWithText("Speak").onFirst().performClick()
        waitFor("Voice is not set up yet")
        tap("Back"); waitFor("Edit patient"); tap("Back"); tap("Settings"); tap("Voice")
        type("Account ID, 32 letters and numbers", "wrong"); type("API token", "t".repeat(40)); tap("Save")
        waitFor("does not look right")
        ui.onNode(hasText("wrong") and hasSetTextAction()).performTextReplacement("0123456789abcdef".repeat(2)); tap("Save")
        waitFor("Voice is set up")
        picture("12-settings-voice")
        assertTrue(app.getSharedPreferences("vault", 0).all.toString().let { "tttt" !in it && "abcdef" !in it })

        tap("Back"); tap("Asha Patil"); tap("+ New visit"); waitFor("Speaking in")
        ui.mainClock.advanceTimeBy(10_000) // Lets the message at the bottom of the screen go away.
        type("What the patient says", "Fever")
        speak(0, "cough for three days.")
        waitFor("Added from speech")
        waitFor("Fever, cough for three days")

        // Offline: the recording is kept, so the doctor need not repeat it.
        app.answer = { _, _ -> throw com.clinic.records.voice.SpeechException("The voice service could not be reached. Check the internet.", true) }
        ui.onAllNodesWithText("Speak")[1].performScrollTo().performClick(); waitFor("Stop, 1 s"); tap("Stop, 1 s")
        waitFor("could not be reached")
        picture("13-voice-offline")
        app.answer = { _, _ -> "Viral fever." }
        scrollTap("Try again")
        ui.waitUntilAtLeastOneExists(hasText("Viral fever") and hasSetTextAction(), 10_000)

        // No answer yet: progress is visible, and Cancel gives the buttons back.
        app.answer = { _, _ -> kotlinx.coroutines.awaitCancellation() }
        ui.onAllNodesWithText("Speak")[0].performScrollTo().performClick(); waitFor("Stop, 1 s"); tap("Stop, 1 s")
        waitFor("Waiting for the text")
        picture("16-voice-waiting")
        tap("Cancel")
        ui.onNodeWithText("Check and save").assertIsEnabled()

        var hint = ""
        ui.onAllNodesWithText("Speak")[2].performScrollTo().performClick(); waitFor("Stop, 1 s")
        app.answer = { language, h -> hint = h; assertEquals("en", language.code); "Parasitamol 650 mg three times a day." }
        picture("14-voice-listening")
        tap("Stop, 1 s")
        waitFor("Paracetamol 650 mg")
        picture("15-voice-medicine")
        assertTrue(hint, "Paracetamol" in hint && "Asha" !in hint)
        scrollTap("Paracetamol 650 mg")
        waitFor("Still to fill in: how often, days")

        app.loud = false
        ui.onAllNodesWithText("Speak")[3].performScrollTo().performClick(); waitFor("Stop, 1 s"); tap("Stop, 1 s")
        waitFor("No speech was heard")
        app.loud = true

        // Leaving the visit while speaking must not add words later.
        app.answer = { _, _ -> "words for nobody" }
        ui.onAllNodesWithText("Speak")[0].performScrollTo().performClick(); waitFor("Stop, 1 s")
        tap("Back"); waitFor("Edit patient"); tap("+ New visit"); waitFor("Continuing the unfinished visit")
        tap("Check and save"); waitFor("Save anyway")
        val draft = VisitContent.fromJson(runBlocking { app.repository.dao.draft(1, 0) }!!.contentJson)
        assertEquals("Fever, cough for three days", draft.complaint)
        assertEquals("Viral fever", draft.diagnosis)
        assertEquals("650 mg", draft.medicines.single().strength)
        assertEquals("", draft.notes)
    }
}
