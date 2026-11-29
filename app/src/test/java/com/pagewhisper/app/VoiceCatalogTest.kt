package com.pagewhisper.app

import com.pagewhisper.app.model.AppSettings
import com.pagewhisper.app.tts.Visible
import com.pagewhisper.app.tts.Voices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The voice list, hiding voices, and repairing settings. */
class VoiceCatalogTest {
    @Test fun theCatalogHasTheDocumentedSize() {
        assertEquals(28, Voices.all.size)
        assertEquals(28, Voices.all.map { it.id }.toSet().size)
    }

    @Test fun hiddenVoicesLeaveTheList() {
        val hidden = listOf("af_heart", "am_adam")
        assertFalse(Visible.kokoro(hidden).any { it.id == "af_heart" })
        assertEquals(26, Visible.kokoro(hidden).size)
        assertEquals(28, Visible.kokoro(emptyList()).size)
    }

    @Test fun theDefaultVoiceIsAKnownVoice() {
        assertTrue(Voices.all.any { it.id == AppSettings().voice })
        assertEquals(3, Voices.sidOf(AppSettings().voice)) // af_heart
    }

    @Test fun badSettingsAreRepaired() {
        val fixed = AppSettings(libSort = "sideways", hiddenVoices = listOf("a", "a", "b")).sanitized()
        assertEquals("recent", fixed.libSort)
        assertEquals(listOf("a", "b"), fixed.hiddenVoices)
        assertEquals("az", AppSettings(libSort = "az").sanitized().libSort)
    }
}
