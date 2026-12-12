package com.example.voxtrap

import android.content.Context
import android.provider.Settings

/**
 * One shared check for "is our accessibility service switched on in Settings".
 *
 * The test screen uses it for the red/green line and for the start gate, and
 * GateRecorder uses it for the a11y= field in the log, so all three always agree.
 *
 * We only read a setting. We never read the screen.
 */
object AccessibilityStatus {

    /**
     * True when the system's enabled-accessibility list contains a service from
     * our package. The list looks like "pkg/pkg.Service:otherpkg/other.Service".
     */
    fun isEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        // Entries are "package/class" pairs joined with ':'. Match only our package.
        val prefix = context.packageName + "/"
        return enabled.split(':').any { it.trim().startsWith(prefix) }
    }
}
