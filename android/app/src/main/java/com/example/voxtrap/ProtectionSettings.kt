package com.example.voxtrap

import android.content.Context

/**
 * The ONLY thing VoxTrap saves: one yes/no setting, "auto_cut".
 * Never store audio, text, numbers or scores here.
 */
object ProtectionSettings {

    private const val FILE = "voxtrap_settings"
    private const val KEY_AUTO_CUT = "auto_cut"

    /** Reads the saved auto-cut setting (default TRUE). */
    fun loadAutoCut(context: Context): Boolean {
        return try {
            context.applicationContext
                .getSharedPreferences(FILE, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_CUT, true)
        } catch (t: Throwable) {
            true
        }
    }

    /** Saves the auto-cut setting. */
    fun saveAutoCut(context: Context, value: Boolean) {
        try {
            context.applicationContext
                .getSharedPreferences(FILE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_CUT, value)
                .apply()
        } catch (t: Throwable) {
            EventLog.add("SET", "could not save auto_cut: ${t.javaClass.simpleName}")
        }
    }

    /** Copies the saved value into PipelineState. Call from the main thread. */
    fun load(context: Context) {
        PipelineState.autoCut = loadAutoCut(context)
    }
}