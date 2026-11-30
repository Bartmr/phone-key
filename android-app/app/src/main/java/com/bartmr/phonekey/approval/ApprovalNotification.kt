package com.bartmr.phonekey.approval

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bartmr.phonekey.R

/**
 * Notification that asks the user to approve a signing request for [keyName]. It is shared by
 * [UserPresenceApprovalRequest] and [UserAuthenticationApprovalRequest] so both present the same
 * channel, copy, and dismissal handling.
 */
internal class ApprovalNotification(
    context: Context,
    private val requestId: String,
    private val keyName: String,
    private val onDismissed: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)

    private var receiverRegistered = false

    private val dismissalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra(EXTRA_REQUEST_ID) != requestId) return
            onDismissed()
        }
    }

    /**
     * Returns whether the notification was posted. It can be unavailable either because the runtime
     * permission is denied (API 33+) or because the user disabled notifications in system settings.
     * Posting anyway would throw SecurityException (API 33+) or silently drop the request, so
     * signal "unable to show" and let the caller deny the request instead.
     */
    fun show(): Boolean {
        if (!notificationManager.areNotificationsEnabled()) return false

        createChannel()
        ContextCompat.registerReceiver(
            appContext,
            dismissalReceiver,
            IntentFilter(ACTION_NOTIFICATION_DISMISSED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true

        val notificationId = notificationId(requestId)
        val intent = Intent(appContext, ApprovalActivity::class.java)
            .putExtra(ApprovalActivity.EXTRA_REQUEST_ID, requestId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            notificationId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        val deleteIntent = PendingIntent.getBroadcast(
            appContext,
            notificationId,
            Intent(ACTION_NOTIFICATION_DISMISSED)
                .setPackage(appContext.packageName)
                .putExtra(EXTRA_REQUEST_ID, requestId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )

        val message = "Allow signing with \"$keyName\"?"
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_key)
            .setContentTitle("Signing requested")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setDeleteIntent(deleteIntent)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        notificationManager.notify(notificationId, notification)
        return true
    }

    fun dismiss() {
        notificationManager.cancel(notificationId(requestId))
    }

    fun close() {
        dismiss()
        if (receiverRegistered) {
            appContext.unregisterReceiver(dismissalReceiver)
            receiverRegistered = false
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Signing approvals",
            NotificationManager.IMPORTANCE_HIGH,
        )
        (appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL_ID = "signing_approvals"
        const val ACTION_NOTIFICATION_DISMISSED =
            "com.bartmr.phonekey.approval.NOTIFICATION_DISMISSED"
        const val EXTRA_REQUEST_ID = "com.bartmr.phonekey.approval.request_id"

        fun notificationId(requestId: String): Int = requestId.hashCode()
    }
}
