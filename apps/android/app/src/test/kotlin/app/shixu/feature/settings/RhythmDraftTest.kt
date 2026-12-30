package app.shixu.feature.settings

import app.shixu.core.network.generated.models.DailyMinuteWindow
import org.junit.Assert.*
import org.junit.Test

class RhythmDraftTest {
    @Test
    fun suggestionsStayWithinShiftAndCannotRepeat() {
        for (start in listOf(0L, 480L, 600L, 780L, 1410L)) {
            val draft = SettingsDraftState(workStartMinute = start, workEndMinute = minOf(1440L, start + 120L))
            val added = draft.copy(preferredFocusWindows = listOf(requireNotNull(draft.suggestedWindow())))
            assertNull(added.suggestedWindow())
            assertNull(added.rhythmValidation())
        }
        val late = SettingsDraftState(workStartMinute = 600L)
        assertEquals(DailyMinuteWindow(startMinute = 600, endMinute = 720), late.suggestedWindow())
        assertNotNull(late.copy(preferredFocusWindows = listOf(DailyMinuteWindow(startMinute = 540, endMinute = 720))).rhythmValidation())
        assertNull(late.copy(workEndMinute = 600).suggestedWindow())
    }

    @Test
    fun lateSaveDoesNotClaimCurrentChangesWereSaved() {
        val sent = SettingsDraftState().rhythmRequest()
        val editing = SettingsDraftState(isSavingEnergyProfile = true, workStartMinute = 630)
        val saved = editing.finishRhythmSave(sent, null)
        assertTrue(saved.rhythmDirty)
        assertEquals(630L, saved.workStartMinute)
        assertFalse(saved.isSavingEnergyProfile)
        assertTrue(saved.rhythmNotice!!.contains("未保存"))
        val failed = editing.finishRhythmSave(sent, "断网")
        assertEquals("断网", failed.rhythmError)
        assertTrue(failed.rhythmDirty)
        assertFalse(failed.finishRhythmSave(failed.rhythmRequest(), null).rhythmDirty)
    }
}
