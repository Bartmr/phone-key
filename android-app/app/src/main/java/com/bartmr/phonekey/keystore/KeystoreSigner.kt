package com.bartmr.phonekey.keystore

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.approval.ApprovalCenter
import com.bartmr.phonekey.approval.ApprovalOutcome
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

    data object KeyInvalidated : SignResult()

    data class Error(val code: Int, val message: String) : SignResult()
}

class KeystoreSigner(
    private val approvalCenter: ApprovalCenter,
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
            val outcome = approvalCenter.awaitApproval(storedKey, null)
            if (outcome !is ApprovalOutcome.Approved) return SignResult.Denied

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

        val outcome = approvalCenter.awaitApproval(storedKey, crypto)
        val authenticationResult = when (outcome) {
            is ApprovalOutcome.Authenticated -> outcome.result
            ApprovalOutcome.Approved,
            ApprovalOutcome.Denied -> return SignResult.Denied
            is ApprovalOutcome.AuthError -> return SignResult.Error(outcome.code, outcome.message)
        }

        val authenticatedSignature = authenticationResult.cryptoObject?.signature
            ?: throw IllegalStateException(
                "CryptoObject signature is null after successful authentication"
            )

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
