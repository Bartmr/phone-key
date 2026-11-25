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

sealed class ApprovalOutcome {
    data object Approved : ApprovalOutcome()
    data object Denied : ApprovalOutcome()
    data class Authenticated(val result: BiometricPrompt.AuthenticationResult) : ApprovalOutcome()
    data class AuthError(val code: Int, val message: String) : ApprovalOutcome()
}

class PendingApproval internal constructor(
    val storedKey: StoredKey,
    val cryptoObject: BiometricPrompt.CryptoObject?,
    internal val outcome: CompletableDeferred<ApprovalOutcome>,
)

class ApprovalCenter(context: Context) {

    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)
    private val lock = Any()
    private val pending = mutableMapOf<String, PendingApproval>()

    private val dismissalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
            resolve(requestId, ApprovalOutcome.Denied)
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

    suspend fun awaitApproval(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject?,
    ): ApprovalOutcome {
        val requestId = UUID.randomUUID().toString()
        val request = PendingApproval(storedKey, cryptoObject, CompletableDeferred())
        synchronized(lock) {
            pending[requestId] = request
        }
        postNotification(requestId, storedKey)

        return try {
            withTimeout(APPROVAL_TIMEOUT_MS) {
                request.outcome.await()
            }
        } catch (_: TimeoutCancellationException) {
            ApprovalOutcome.Denied
        } finally {
            resolve(requestId, ApprovalOutcome.Denied)
        }
    }

    fun getPending(requestId: String): PendingApproval? =
        synchronized(lock) {
            pending[requestId]
        }

    fun dismissNotification(requestId: String) {
        cancelNotification(requestId)
    }

    fun respond(requestId: String, approved: Boolean) {
        resolve(requestId, if (approved) ApprovalOutcome.Approved else ApprovalOutcome.Denied)
    }

    fun completeAuthentication(requestId: String, result: BiometricPrompt.AuthenticationResult) {
        resolve(requestId, ApprovalOutcome.Authenticated(result))
    }

    fun failAuthentication(requestId: String, code: Int, message: String) {
        resolve(requestId, ApprovalOutcome.AuthError(code, message))
    }

    private fun resolve(requestId: String, outcome: ApprovalOutcome) {
        val request = synchronized(lock) {
            pending.remove(requestId)
        } ?: return
        if (request.outcome.complete(outcome)) {
            cancelNotification(requestId)
        }
    }

    private fun postNotification(requestId: String, storedKey: StoredKey) {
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
    }

    private fun cancelNotification(requestId: String) {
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
        private const val APPROVAL_TIMEOUT_MS = 60_000L
        private const val ACTION_NOTIFICATION_DISMISSED =
            "com.bartmr.phonekey.approval.NOTIFICATION_DISMISSED"
        private const val EXTRA_REQUEST_ID = "com.bartmr.phonekey.approval.request_id"

        private fun notificationId(requestId: String): Int = requestId.hashCode()
    }
}
