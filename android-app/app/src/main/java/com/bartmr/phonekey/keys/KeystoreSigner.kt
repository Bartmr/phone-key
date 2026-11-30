package com.bartmr.phonekey.keys

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.approval.ApprovalRequestCreationResult
import com.bartmr.phonekey.approval.AuthenticationOutcome
import com.bartmr.phonekey.approval.UserAuthenticationApprovalRequest
import com.bartmr.phonekey.approval.UserPresenceApprovalRequest
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature

sealed class SignResult {
    data class Success(val signature: ByteArray) : SignResult() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as Success

            return signature.contentEquals(other.signature)
        }

        override fun hashCode(): Int {
            return signature.contentHashCode()
        }
    }

    data object Denied : SignResult()

    data object Busy : SignResult()

    data object KeyInvalidated : SignResult()

    data class Error(val code: Int, val message: String) : SignResult()
}

class KeystoreSigner(
    private val createUserPresenceApprovalRequest:
        (StoredKey) -> ApprovalRequestCreationResult<UserPresenceApprovalRequest>,
    private val createUserAuthenticationApprovalRequest:
        (StoredKey, BiometricPrompt.CryptoObject) ->
            ApprovalRequestCreationResult<UserAuthenticationApprovalRequest>,
) {

    fun getPublicKeyBytes(entry: KeyStore.PrivateKeyEntry): ByteArray {
        return entry.certificate.publicKey.encoded
    }

    suspend fun sign(
        privateKey: PrivateKey,
        data: ByteArray,
        algorithm: String,
        storedKey: StoredKey,
    ): SignResult {
        if (!storedKey.userAuthenticationRequired) {
            val request = when (val created = createUserPresenceApprovalRequest(storedKey)) {
                is ApprovalRequestCreationResult.Created -> created.request
                ApprovalRequestCreationResult.Busy -> return SignResult.Busy
            }
            if (!request.awaitUserApproval()) return SignResult.Denied

            val signature = Signature.getInstance(algorithm)
            signature.initSign(privateKey)
            signature.update(data)
            return SignResult.Success(signature.sign())
        }

        val signature = Signature.getInstance(algorithm)
        try {
            signature.initSign(privateKey)
        } catch (_: KeyPermanentlyInvalidatedException) {
            return SignResult.KeyInvalidated
        }
        val crypto = BiometricPrompt.CryptoObject(signature)

        val request =
            when (val created = createUserAuthenticationApprovalRequest(storedKey, crypto)) {
            is ApprovalRequestCreationResult.Created -> created.request
            ApprovalRequestCreationResult.Busy -> return SignResult.Busy
        }
        val outcome = request.awaitAuthentication()
        val authenticatedSignature = when (outcome) {
            is AuthenticationOutcome.Success ->
                outcome.result.cryptoObject?.signature
                    ?: throw IllegalStateException(
                        "CryptoObject signature is null after successful authentication"
                    )
            AuthenticationOutcome.Denied -> return SignResult.Denied
            is AuthenticationOutcome.Error -> return SignResult.Error(outcome.code, outcome.message)
        }

        val signatureBytes = try {
            authenticatedSignature.update(data)
            authenticatedSignature.sign()
        } catch (_: KeyPermanentlyInvalidatedException) {
            return SignResult.KeyInvalidated
        }
        return SignResult.Success(signatureBytes)
    }

    companion object {
        fun deriveAlgorithm(storedKey: StoredKey): String {
            return when (storedKey.algorithm) {
                KeyProperties.KEY_ALGORITHM_HMAC_SHA256 -> storedKey.algorithm
                KeyProperties.KEY_ALGORITHM_EC, KeyProperties.KEY_ALGORITHM_RSA -> {
                    val digest = storedKey.digests.firstOrNull() ?: KeyProperties.DIGEST_SHA256
                    val digestSuffix = digest.replace("-", "")
                    val keyAlgorithm = when (storedKey.algorithm) {
                        KeyProperties.KEY_ALGORITHM_EC -> "ECDSA"
                        else -> "RSA"
                    }
                    "${digestSuffix}with$keyAlgorithm"
                }
                else -> storedKey.algorithm
            }
        }
    }
}
