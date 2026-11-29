package com.bartmr.phonekey.approval

import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.keys.StoredKey

class ApprovalCoordinator(
    private val requests: ApprovalRequests,
    private val notifier: ApprovalNotifier,
) {

    suspend fun awaitUserApproval(storedKey: StoredKey): Boolean {
        val request = requests.create(storedKey, cryptoObject = null)
        return try {
            // If the notification cannot be shown (permission denied or notifications disabled)
            // there is no way for the user to approve, so deny instead of leaking the request or
            // throwing from notify().
            if (!notifier.show(request.id, storedKey)) {
                false
            } else {
                requests.awaitUserApproval(request)
            }
        } finally {
            requests.deny(request.id)
            notifier.cancel(request.id)
        }
    }

    suspend fun awaitUserAuthentication(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject,
    ): AuthenticationOutcome {
        val request = requests.create(storedKey, cryptoObject)
        return try {
            if (!notifier.show(request.id, storedKey)) {
                AuthenticationOutcome.Denied
            } else {
                requests.awaitAuthentication(request)
            }
        } finally {
            requests.deny(request.id)
            notifier.cancel(request.id)
        }
    }

    fun getPending(requestId: String): PendingApproval? = requests.getPending(requestId)

    fun dismissNotification(requestId: String) {
        notifier.cancel(requestId)
    }

    fun respond(requestId: String, approved: Boolean) {
        requests.respond(requestId, approved)
        notifier.cancel(requestId)
    }

    fun completeAuthentication(requestId: String, result: BiometricPrompt.AuthenticationResult) {
        requests.completeAuthentication(requestId, result)
        notifier.cancel(requestId)
    }

    fun failAuthentication(requestId: String, code: Int, message: String) {
        requests.failAuthentication(requestId, code, message)
        notifier.cancel(requestId)
    }
}
