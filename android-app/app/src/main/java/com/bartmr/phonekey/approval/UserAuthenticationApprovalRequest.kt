package com.bartmr.phonekey.approval

import android.content.Context
import androidx.biometric.BiometricPrompt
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

private sealed interface AuthResult {
    data object Denied : AuthResult
    data class Authenticated(val result: BiometricPrompt.AuthenticationResult) : AuthResult
    data class Error(val code: Int, val message: String) : AuthResult
}

class UserAuthenticationApprovalRequest(
    context: Context,
    val storedKey: StoredKey,
    val cryptoObject: BiometricPrompt.CryptoObject,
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
    private val outcome = CompletableDeferred<AuthResult>()

    @Volatile
    private var finished = false

    suspend fun awaitAuthentication(): AuthenticationOutcome {
        if (!notification.show()) {
            finish()
            return AuthenticationOutcome.Denied
        }

        return when (val result = awaitOutcome()) {
            is AuthResult.Authenticated -> AuthenticationOutcome.Success(result.result)
            AuthResult.Denied -> AuthenticationOutcome.Denied
            is AuthResult.Error -> AuthenticationOutcome.Error(result.code, result.message)
        }
    }

    fun completeAuthentication(result: BiometricPrompt.AuthenticationResult) {
        resolve(AuthResult.Authenticated(result))
    }

    fun failAuthentication(code: Int, message: String) {
        resolve(AuthResult.Error(code, message))
    }

    fun deny() {
        resolve(AuthResult.Denied)
    }

    fun dismissNotification() {
        notification.dismiss()
    }

    private suspend fun awaitOutcome(): AuthResult =
        try {
            withTimeout(APPROVAL_TIMEOUT_MS) {
                outcome.await()
            }
        } catch (_: TimeoutCancellationException) {
            AuthResult.Denied
        } finally {
            finish()
        }

    private fun resolve(value: AuthResult) {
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
