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
import com.bartmr.phonekey.keys.StoredKey

class ApprovalNotifier(
    context: Context,
    private val onNotificationDismissed: (requestId: String) -> Unit,
) {

    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)

    private val dismissalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
            onNotificationDismissed(requestId)
        }
    }

    init {
        createChannel()
        ContextCompat.registerReceiver(
            appContext,
            dismissalReceiver,
            IntentFilter(ACTION_NOTIFICATION_DISMISSED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun show(requestId: String, storedKey: StoredKey): Boolean {
        // Notifications can be unavailable either because the runtime permission is denied
        // (API 33+) or because the user disabled them in system settings. Posting anyway would
        // throw SecurityException (API 33+) or silently drop the request, so signal "unable to
        // show" and let the caller deny the request instead.
        if (!notificationManager.areNotificationsEnabled()) return false

        val id = notificationId(requestId)
        val intent = Intent(appContext, ApprovalActivity::class.java)
            .putExtra(ApprovalActivity.EXTRA_REQUEST_ID, requestId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        val deleteIntent = PendingIntent.getBroadcast(
            appContext,
            id,
            Intent(ACTION_NOTIFICATION_DISMISSED)
                .setPackage(appContext.packageName)
                .putExtra(EXTRA_REQUEST_ID, requestId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )

        val message = "Allow signing with \"${storedKey.name}\"?"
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

        notificationManager.notify(id, notification)
        return true
    }

    fun cancel(requestId: String) {
        notificationManager.cancel(notificationId(requestId))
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

    companion object {
        private const val CHANNEL_ID = "signing_approvals"
        private const val ACTION_NOTIFICATION_DISMISSED =
            "com.bartmr.phonekey.approval.NOTIFICATION_DISMISSED"
        private const val EXTRA_REQUEST_ID = "com.bartmr.phonekey.approval.request_id"

        private fun notificationId(requestId: String): Int = requestId.hashCode()
    }
}
