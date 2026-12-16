package com.bartmr.phonekey.approval

import android.content.Context
import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.keys.StoredKey

class ApprovalRequestSlot(context: Context) {
    private val context = context.applicationContext
    private val lock = Any()

    @Volatile
    var approvalRequest: ApprovalRequest? = null
        private set

    fun createUserPresenceApprovalRequest(
        storedKey: StoredKey,
        operation: KeyOperation,
    ): ApprovalRequestCreationResult<UserPresenceApprovalRequest> =
        register {
            UserPresenceApprovalRequest(
                context = context,
                storedKey = storedKey,
                operation = operation,
                onFinished = ::onRequestFinished,
            )
        }

    fun createUserAuthenticationApprovalRequest(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject,
        operation: KeyOperation,
    ): ApprovalRequestCreationResult<UserAuthenticationApprovalRequest> =
        register {
            UserAuthenticationApprovalRequest(
                context = context,
                storedKey = storedKey,
                cryptoObject = cryptoObject,
                operation = operation,
                onFinished = ::onRequestFinished,
            )
        }

    private fun <T : ApprovalRequest> register(create: () -> T): ApprovalRequestCreationResult<T> =
        synchronized(lock) {
            if (approvalRequest != null) {
                ApprovalRequestCreationResult.Busy
            } else {
                ApprovalRequestCreationResult.Created(create().also { approvalRequest = it })
            }
        }

    private fun onRequestFinished(request: ApprovalRequest) {
        synchronized(lock) {
            if (approvalRequest === request) approvalRequest = null
        }
    }
}
