package com.bartmr.phonekey.approval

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

internal sealed interface ApprovalOutcome {
    data object Approved : ApprovalOutcome
    data object Denied : ApprovalOutcome
    data class Authenticated(val result: BiometricPrompt.AuthenticationResult) : ApprovalOutcome
    data class AuthError(val code: Int, val message: String) : ApprovalOutcome
}

class PendingApproval internal constructor(
    val id: String,
    val storedKey: StoredKey,
    val cryptoObject: BiometricPrompt.CryptoObject?,
    internal val outcome: CompletableDeferred<ApprovalOutcome>,
)

class ApprovalRequests {

    private val lock = Any()
    private val pending = mutableMapOf<String, PendingApproval>()

    fun create(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject?,
    ): PendingApproval {
        val request = PendingApproval(
            id = UUID.randomUUID().toString(),
            storedKey = storedKey,
            cryptoObject = cryptoObject,
            outcome = CompletableDeferred(),
        )
        synchronized(lock) {
            pending[request.id] = request
        }
        return request
    }

    fun getPending(requestId: String): PendingApproval? =
        synchronized(lock) {
            pending[requestId]
        }

    suspend fun awaitUserApproval(request: PendingApproval): Boolean =
        when (val outcome = await(request)) {
            ApprovalOutcome.Approved -> true
            ApprovalOutcome.Denied -> false
            is ApprovalOutcome.Authenticated ->
                error("Request '${request.id}' expects authentication, not user approval")
            is ApprovalOutcome.AuthError ->
                error("Request '${request.id}' expects authentication, not user approval")
        }

    suspend fun awaitAuthentication(request: PendingApproval): AuthenticationOutcome =
        when (val outcome = await(request)) {
            is ApprovalOutcome.Authenticated -> AuthenticationOutcome.Success(outcome.result)
            ApprovalOutcome.Denied -> AuthenticationOutcome.Denied
            is ApprovalOutcome.AuthError -> AuthenticationOutcome.Error(outcome.code, outcome.message)
            ApprovalOutcome.Approved ->
                error("Request '${request.id}' expects user approval, not authentication")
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

    fun deny(requestId: String) {
        resolve(requestId, ApprovalOutcome.Denied)
    }

    private suspend fun await(request: PendingApproval): ApprovalOutcome =
        try {
            withTimeout(APPROVAL_TIMEOUT_MS) {
                request.outcome.await()
            }
        } catch (_: TimeoutCancellationException) {
            ApprovalOutcome.Denied
        }

    private fun resolve(requestId: String, outcome: ApprovalOutcome) {
        val request = synchronized(lock) {
            pending.remove(requestId)
        } ?: return
        request.outcome.complete(outcome)
    }

    companion object {
        private const val APPROVAL_TIMEOUT_MS = 60_000L
    }
}
