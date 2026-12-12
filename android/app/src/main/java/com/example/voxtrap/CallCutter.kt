package com.example.voxtrap

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

/**
 * Ends the current call. This is the "we found a scam" action.
 *
 * It needs ANSWER_PHONE_CALLS. When a call is really ended, we also post a
 * notification so the user can see why the call dropped.
 */
object CallCutter {

    private const val CHANNEL_ID = "voxtrap_alerts"
    private const val NOTIF_ID = 7

    @Suppress("DEPRECATION") // endCall() is deprecated but still the normal API for this.
    fun endCall(context: Context, reason: String): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add("CUT", "ANSWER_PHONE_CALLS missing")
            return false
        }

        var ended = false
        try {
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            ended = telecom.endCall()
        } catch (e: SecurityException) {
            EventLog.add("CUT", "endCall failed: SecurityException ${e.message}")
        } catch (e: Exception) {
            EventLog.add("CUT", "endCall failed: ${e.javaClass.simpleName} ${e.message}")
        }

        EventLog.add("CUT", "endCall() returned $ended reason=$reason")

        if (ended) {
            postNotification(context)
        }
        return ended
    }

    /** Shows "VoxTrap ended a suspicious call". */
    private fun postNotification(context: Context) {
        // On Android 13+ showing a notification needs a runtime permission.
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add("CUT", "POST_NOTIFICATIONS missing - no notification")
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "VoxTrap alerts",
                NotificationManager.IMPORTANCE_HIGH
            )
        )

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle("VoxTrap")
            .setContentText("VoxTrap ended a suspicious call")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIF_ID, notification)
    }
}
