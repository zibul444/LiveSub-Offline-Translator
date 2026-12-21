package com.example.service

import android.content.Context

/** One source selection for the main screen and a fresh start from the overlay. */
internal object CaptureInputPreference {
    private const val FILE = "capture_input"
    private const val MIC = "microphone"

    fun usesMicrophone(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(MIC, false)

    fun save(context: Context, useMicrophone: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putBoolean(MIC, useMicrophone).apply()
    }
}
