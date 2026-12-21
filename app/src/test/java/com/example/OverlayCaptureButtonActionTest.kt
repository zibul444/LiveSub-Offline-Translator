package com.example

import com.example.service.OverlayCaptureButtonAction
import com.example.service.OverlayPausePhase
import com.example.service.overlayCaptureButtonAction
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayCaptureButtonActionTest {
    @Test
    fun playWithoutAnActiveSessionOpensCaptureConsent() {
        assertEquals(OverlayCaptureButtonAction.START, overlayCaptureButtonAction(false, OverlayPausePhase.LIVE))
    }

    @Test
    fun activeSessionsPauseOrResumeAndCannotBeInterruptedWhileDraining() {
        assertEquals(OverlayCaptureButtonAction.PAUSE, overlayCaptureButtonAction(true, OverlayPausePhase.LIVE))
        assertEquals(OverlayCaptureButtonAction.RESUME, overlayCaptureButtonAction(true, OverlayPausePhase.PAUSED))
        assertEquals(OverlayCaptureButtonAction.WAIT, overlayCaptureButtonAction(true, OverlayPausePhase.FINISHING))
    }
}
