package com.example.service

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.MicStartDecision
import com.example.micStartDecision
import com.example.R
import com.example.data.SettingsRepository
import com.example.i18n.uiText
import com.example.overlay.FloatingSubtitleService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Transparent trampoline Activity to launch MediaProjection permission dialog
 * on behalf of Quick Settings or the overlay. The overlay can also ask to start the microphone.
 */
class MediaProjectionTrampolineActivity : ComponentActivity() {
    private val fromOverlay get() = intent.getBooleanExtra(EXTRA_FROM_OVERLAY, false)
    private var overlayUsesMic = false
    private var pendingMicStart = false
    private var waitingForService = false

    private val overlayAudioPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && hasRecordAudioPermission()) startRequestedOverlaySource()
        else showErrorAndFinish(uiText(R.string.ui_permission_denied_audio_recording))
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            // Start internal capture foreground service with granted MediaProjection token
            val captureIntent = Intent(this, AudioCaptureService::class.java).apply {
                action = AudioCaptureService.ACTION_START_INTERNAL_CAPTURE
                putExtra(AudioCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(AudioCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            if (fromOverlay) {
                startOverlayCapture(captureIntent)
                return@registerForActivityResult
            }
            lifecycleScope.launch {
                // Same as Start in the app: open the floating window only if "Open subtitles
                // when starting" is on (and drawing over apps is allowed)
                val openWindow = try {
                    SettingsRepository(this@MediaProjectionTrampolineActivity).settingsFlow.first().isAutoOverlayEnabled
                } catch (e: Exception) {
                    true
                }
                // Window first: if the capture fails right away, the service can close it again
                if (openWindow && android.provider.Settings.canDrawOverlays(this@MediaProjectionTrampolineActivity)) {
                    val overlayIntent = Intent(this@MediaProjectionTrampolineActivity, FloatingSubtitleService::class.java).apply {
                        action = FloatingSubtitleService.ACTION_START_OVERLAY
                    }
                    startService(overlayIntent)
                }
                ContextCompat.startForegroundService(this@MediaProjectionTrampolineActivity, captureIntent)
                Toast.makeText(this@MediaProjectionTrampolineActivity, uiText(R.string.ui_live_subtitles_started_from_quick_settings), Toast.LENGTH_SHORT).show()
                finish()
            }
        } else {
            Toast.makeText(this, uiText(R.string.ui_live_subtitles_permission_cancelled), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (fromOverlay) {
            if (AudioCaptureService.isServiceRunning.value) {
                finish()
                return
            }
            overlayUsesMic = savedInstanceState?.getBoolean(STATE_USES_MIC)
                ?: CaptureInputPreference.usesMicrophone(this)
            pendingMicStart = savedInstanceState?.getBoolean(STATE_PENDING_MIC) ?: false
            waitingForService = savedInstanceState?.getBoolean(STATE_WAITING_FOR_SERVICE) ?: false
            if (overlayUsesMic) showMicrophoneCard()
            if (waitingForService) {
                waitForOverlayService()
            } else if (savedInstanceState == null) {
                if (hasRecordAudioPermission()) startRequestedOverlaySource()
                else overlayAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        if (savedInstanceState != null) return

        // Phone-audio capture also needs the record-audio permission. The app asks for it on
        // Start; without it the capture could not start, so send the user there instead.
        if (!hasRecordAudioPermission()) {
            Toast.makeText(this, uiText(R.string.ui_allow_audio_recording_first_press_start_in), Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }

        launchScreenConsent()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!fromOverlay) return
        outState.putBoolean(STATE_USES_MIC, overlayUsesMic)
        outState.putBoolean(STATE_PENDING_MIC, pendingMicStart)
        outState.putBoolean(STATE_WAITING_FOR_SERVICE, waitingForService)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (fromOverlay) window.decorView.post { startPendingMicrophoneIfReady() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (fromOverlay && hasFocus) startPendingMicrophoneIfReady()
    }

    private fun hasRecordAudioPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startRequestedOverlaySource() {
        if (overlayUsesMic) {
            pendingMicStart = true
            startPendingMicrophoneIfReady()
        } else {
            launchScreenConsent()
        }
    }

    private fun startPendingMicrophoneIfReady() {
        if (isFinishing || isDestroyed) return
        val decision = micStartDecision(
            pending = pendingMicStart,
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
            focused = hasWindowFocus(),
            hasPermission = hasRecordAudioPermission(),
        )
        when (decision) {
            MicStartDecision.WAIT -> Unit
            MicStartDecision.REQUEST_PERMISSION -> {
                pendingMicStart = false
                overlayAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            MicStartDecision.START -> {
                pendingMicStart = false
                startOverlayCapture(Intent(this, AudioCaptureService::class.java).apply {
                    action = AudioCaptureService.ACTION_START_MIC_CAPTURE
                })
            }
        }
    }

    private fun startOverlayCapture(captureIntent: Intent) {
        if (waitingForService || isFinishing) return
        if (!hasRecordAudioPermission()) {
            showErrorAndFinish(uiText(R.string.ui_permission_denied_audio_recording))
            return
        }
        if (AudioCaptureService.isServiceRunning.value) {
            finish()
            return
        }
        try {
            ContextCompat.startForegroundService(this, captureIntent)
            waitingForService = true
            waitForOverlayService()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Android rejected the overlay capture start", e)
            showErrorAndFinish(uiText(R.string.ui_capture_error))
        }
    }

    private fun waitForOverlayService() {
        lifecycleScope.launch {
            // In microphone mode keep a real foreground window until the service is promoted.
            val started = withTimeoutOrNull(4_000L) { AudioCaptureService.isServiceRunning.first { it } }
            if (started == true) finish()
            else showErrorAndFinish(uiText(R.string.ui_capture_error))
        }
    }

    private fun showMicrophoneCard() {
        val scale = resources.displayMetrics.density
        val padding = (18 * scale).toInt()
        setContentView(TextView(this).apply {
            text = uiText(R.string.ui_overlay_starting_microphone)
            textSize = 16f
            setPadding(padding, padding, padding, padding)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xFF202124.toInt())
                cornerRadius = 12 * scale
            }
        })
    }

    private fun showErrorAndFinish(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun launchScreenConsent() {
        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mediaProjectionManager != null) {
            try {
                mediaProjectionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
            } catch (e: Exception) {
                Toast.makeText(this, uiText(R.string.ui_failed_to_launch_screen_capture, e.localizedMessage), Toast.LENGTH_SHORT).show()
                finish()
            }
        } else {
            Toast.makeText(this, uiText(R.string.ui_media_projection_not_available), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    companion object {
        internal const val EXTRA_FROM_OVERLAY = "from_overlay"
        private const val TAG = "OverlayCapturePrompt"
        private const val STATE_USES_MIC = "overlay_uses_mic"
        private const val STATE_PENDING_MIC = "pending_overlay_mic"
        private const val STATE_WAITING_FOR_SERVICE = "overlay_waiting_for_service"
    }
}
