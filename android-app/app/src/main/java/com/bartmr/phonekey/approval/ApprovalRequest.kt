package com.bartmr.phonekey.approval

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.biometric.BiometricPrompt
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bartmr.phonekey.R
import com.bartmr.phonekey.keys.StoredKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID

sealed interface AuthenticationOutcome {
    data class Success(val result: BiometricPrompt.AuthenticationResult) : AuthenticationOutcome
    data object Denied : AuthenticationOutcome
    data class Error(val code: Int, val message: String) : AuthenticationOutcome
}

private sealed interface ApprovalOutcome {
    data object Approved : ApprovalOutcome
    data object Denied : ApprovalOutcome
    data class Authenticated(val result: BiometricPrompt.AuthenticationResult) : ApprovalOutcome
    data class AuthError(val code: Int, val message: String) : ApprovalOutcome
}

class ApprovalRequest(
    context: Context,
    val storedKey: StoredKey,
    val cryptoObject: BiometricPrompt.CryptoObject?,
    private val onFinished: (ApprovalRequest) -> Unit,
) {
    val id: String = UUID.randomUUID().toString()

    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)
    private val outcome = CompletableDeferred<ApprovalOutcome>()

    private var receiverRegistered = false

    @Volatile
    private var finished = false

    private val dismissalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra(EXTRA_REQUEST_ID) != id) return
            respond(approved = false)
        }
    }

    suspend fun awaitUserApproval(): Boolean {
        // If the notification cannot be shown (permission denied or notifications disabled)
        // there is no way for the user to approve, so deny instead of leaking the request or
        // throwing from notify().
        if (!showNotification()) {
            finish()
            return false
        }

        return when (val result = awaitOutcome()) {
            ApprovalOutcome.Approved -> true
            ApprovalOutcome.Denied -> false
            is ApprovalOutcome.Authenticated ->
                error("Request '$id' expects authentication, not user approval")
            is ApprovalOutcome.AuthError ->
                error("Request '$id' expects authentication, not user approval")
        }
    }

    suspend fun awaitAuthentication(): AuthenticationOutcome {
        if (!showNotification()) {
            finish()
            return AuthenticationOutcome.Denied
        }

        return when (val result = awaitOutcome()) {
            is ApprovalOutcome.Authenticated -> AuthenticationOutcome.Success(result.result)
            ApprovalOutcome.Denied -> AuthenticationOutcome.Denied
            is ApprovalOutcome.AuthError -> AuthenticationOutcome.Error(result.code, result.message)
            ApprovalOutcome.Approved ->
                error("Request '$id' expects user approval, not authentication")
        }
    }

    fun respond(approved: Boolean) {
        resolve(if (approved) ApprovalOutcome.Approved else ApprovalOutcome.Denied)
    }

    fun completeAuthentication(result: BiometricPrompt.AuthenticationResult) {
        resolve(ApprovalOutcome.Authenticated(result))
    }

    fun failAuthentication(code: Int, message: String) {
        resolve(ApprovalOutcome.AuthError(code, message))
    }

    fun dismissNotification() {
        notificationManager.cancel(notificationId(id))
    }

    private suspend fun awaitOutcome(): ApprovalOutcome =
        try {
            withTimeout(APPROVAL_TIMEOUT_MS) {
                outcome.await()
            }
        } catch (_: TimeoutCancellationException) {
            ApprovalOutcome.Denied
        } finally {
            finish()
        }

    private fun resolve(value: ApprovalOutcome) {
        if (finished) return
        outcome.complete(value)
        dismissNotification()
    }

    private fun showNotification(): Boolean {
        // Notifications can be unavailable either because the runtime permission is denied
        // (API 33+) or because the user disabled them in system settings. Posting anyway would
        // throw SecurityException (API 33+) or silently drop the request, so signal "unable to
        // show" and let the caller deny the request instead.
        if (!notificationManager.areNotificationsEnabled()) return false

        createChannel()
        ContextCompat.registerReceiver(
            appContext,
            dismissalReceiver,
            IntentFilter(ACTION_NOTIFICATION_DISMISSED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true

        val notificationId = notificationId(id)
        val intent = Intent(appContext, ApprovalActivity::class.java)
            .putExtra(ApprovalActivity.EXTRA_REQUEST_ID, id)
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
                .putExtra(EXTRA_REQUEST_ID, id),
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

        notificationManager.notify(notificationId, notification)
        return true
    }

    private fun finish() {
        if (finished) return
        finished = true
        dismissNotification()
        if (receiverRegistered) {
            appContext.unregisterReceiver(dismissalReceiver)
            receiverRegistered = false
        }
        onFinished(this)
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
        private const val APPROVAL_TIMEOUT_MS = 60_000L

        private fun notificationId(requestId: String): Int = requestId.hashCode()
    }
}
