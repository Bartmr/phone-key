package com.bartmr.phonekey.approval

import android.content.Context
import com.bartmr.phonekey.keys.StoredKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID

private sealed interface ApprovalOutcome {
    data object Approved : ApprovalOutcome
    data object Denied : ApprovalOutcome
}

class UserPresenceApprovalRequest(
    context: Context,
    val storedKey: StoredKey,
    override val operation: KeyOperation,
    private val onFinished: (ApprovalRequest) -> Unit,
) : ApprovalRequest {

    override val id: String = UUID.randomUUID().toString()

    private val notification = ApprovalNotification(
        context = context,
        requestId = id,
        keyName = storedKey.name,
        operation = operation,
        onDismissed = ::deny,
    )
    private val outcome = CompletableDeferred<ApprovalOutcome>()

    @Volatile
    private var finished = false

    suspend fun awaitUserApproval(): Boolean {
        if (!notification.show()) {
            finish()
            return false
        }

        return when (awaitOutcome()) {
            ApprovalOutcome.Approved -> true
            ApprovalOutcome.Denied -> false
        }
    }

    fun approve() {
        resolve(ApprovalOutcome.Approved)
    }

    fun deny() {
        resolve(ApprovalOutcome.Denied)
    }

    fun dismissNotification() {
        notification.dismiss()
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
        notification.dismiss()
    }

    private fun finish() {
        if (finished) return
        finished = true
        notification.close()
        onFinished(this)
    }
}
