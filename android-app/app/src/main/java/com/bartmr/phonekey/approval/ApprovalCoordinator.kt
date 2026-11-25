package com.bartmr.phonekey.approval

import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.keys.StoredKey

class ApprovalCoordinator(
    private val requests: ApprovalRequests,
    private val notifier: ApprovalNotifier,
) {

    suspend fun awaitUserApproval(storedKey: StoredKey): Boolean {
        val request = requests.create(storedKey, cryptoObject = null)
        notifier.show(request.id, storedKey)
        return try {
            requests.awaitUserApproval(request)
        } finally {
            requests.deny(request.id)
            notifier.cancel(request.id)
        }
    }

    suspend fun awaitAuthentication(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject,
    ): AuthenticationOutcome {
        val request = requests.create(storedKey, cryptoObject)
        notifier.show(request.id, storedKey)
        return try {
            requests.awaitAuthentication(request)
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
