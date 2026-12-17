package com.example.voxtrap

import android.content.Context
import android.provider.Settings

/**
 * Shared checks for our accessibility service.
 *
 * isEnabled only reads the Settings switch. isReady also requires the service
 * to be connected, because Android can leave the switch on while the service
 * is crashed and not bound.
 *
 * We only read a setting and check our own service instance. We never read the screen.
 */
object AccessibilityStatus {

    /**
     * True when the system's enabled-accessibility list contains a service from
     * our package. The list looks like "pkg/pkg.Service:otherpkg/other.Service".
     *
     * This only means the switch is on in Settings. Android can still have the
     * service marked as crashed and not bound, so use [isReady] before starting
     * protection.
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

    /**
     * True when the system has actually connected our accessibility service
     * to this app process. The service runs in the same process, so the
     * instance is set in onServiceConnected and cleared on disconnect.
     */
    fun isConnected(): Boolean = VoxAccessibilityService.instance != null

    /**
     * True only when Settings lists the service and it is really connected.
     * Use this for the setup checklist and the protection start gate.
     */
    fun isReady(context: Context): Boolean = isEnabled(context) && isConnected()
}
