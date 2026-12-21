package com.example.service

internal enum class OverlayCaptureButtonAction { START, PAUSE, RESUME, WAIT }

internal fun overlayCaptureButtonAction(
    isRunning: Boolean,
    pausePhase: OverlayPausePhase,
): OverlayCaptureButtonAction = when {
    pausePhase == OverlayPausePhase.FINISHING -> OverlayCaptureButtonAction.WAIT
    !isRunning -> OverlayCaptureButtonAction.START
    pausePhase == OverlayPausePhase.PAUSED -> OverlayCaptureButtonAction.RESUME
    else -> OverlayCaptureButtonAction.PAUSE
}
