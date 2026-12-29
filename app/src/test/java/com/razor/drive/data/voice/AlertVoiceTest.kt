package com.razor.drive.data.voice

import com.razor.drive.model.RoadAlertCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertVoiceTest {

    @Test
    fun alertSpeechRes_hasItsOwnPhraseForEveryCategory() {
        val ids = RoadAlertCategory.entries.map(::alertSpeechRes)

        assertTrue(ids.all { it != 0 })
        assertEquals("every category has its own spoken phrase", ids.size, ids.toSet().size)
    }
}
