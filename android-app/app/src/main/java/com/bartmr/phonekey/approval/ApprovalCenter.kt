package com.bartmr.phonekey.approval

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.biometric.BiometricPrompt
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bartmr.phonekey.R
import com.bartmr.phonekey.keystore.StoredKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
) {
    @Volatile
    internal var opened = false
}

class ApprovalCenter(context: Context) {

    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)
    private val lock = Any()
    private val pending = mutableMapOf<String, PendingApproval>()

    init {
        createChannel()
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

        return coroutineScope {
            val dismissalWatcher = launch { watchForDismissal(requestId, request) }
            try {
                withTimeout(APPROVAL_TIMEOUT_MS) {
                    request.outcome.await()
                }
            } catch (_: TimeoutCancellationException) {
                resolve(requestId, ApprovalOutcome.Denied)
                ApprovalOutcome.Denied
            } finally {
                dismissalWatcher.cancel()
            }
        }
    }

    fun getPending(requestId: String): PendingApproval? =
        synchronized(lock) {
            pending[requestId]
        }

    fun markOpened(requestId: String) {
        synchronized(lock) {
            pending[requestId]?.opened = true
        }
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

    private suspend fun watchForDismissal(requestId: String, request: PendingApproval) {
        val id = notificationId(requestId)
        var misses = 0
        while (true) {
            delay(DISMISAL_POLL_INTERVAL_MS)
            val stillPosted = notificationManager
                .getActiveNotifications()
                .any { it.id == id }
            if (stillPosted || request.opened) {
                misses = 0
                continue
            }
            misses++
            if (misses >= DISMISSAL_MISSES_BEFORE_DENY) {
                resolve(requestId, ApprovalOutcome.Denied)
                return
            }
        }
    }

    private fun postNotification(requestId: String, storedKey: StoredKey) {
        val intent = Intent(appContext, ApprovalActivity::class.java)
            .putExtra(ApprovalActivity.EXTRA_REQUEST_ID, requestId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            notificationId(requestId),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )

        val message = "Allow signing with \"${storedKey.name}\"?"
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_key)
            .setContentTitle("Signing requested")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(notificationId(requestId), notification)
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
        private const val DISMISAL_POLL_INTERVAL_MS = 1_000L
        private const val DISMISSAL_MISSES_BEFORE_DENY = 2

        private fun notificationId(requestId: String): Int = requestId.hashCode()
    }
}
