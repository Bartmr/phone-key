package com.bartmr.phonekey.keys

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.approval.ApprovalRequestCreationResult
import com.bartmr.phonekey.approval.ApprovalRequestSlot
import com.bartmr.phonekey.approval.AuthenticationOutcome
import com.bartmr.phonekey.approval.KeyOperation
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec

sealed class CipherResult {
    data class Success(val bytes: ByteArray, val iv: ByteArray?) : CipherResult()

    data object Denied : CipherResult()

    data object Busy : CipherResult()

    data object KeyInvalidated : CipherResult()

    data class BadRequest(val code: Int, val message: String) : CipherResult()
}

sealed interface CipherSpec {
    data class Aes(val transformation: String, val blockMode: String) : CipherSpec

    data class Rsa(val transformation: String) : CipherSpec
}

class KeystoreCipher(
    private val approvalRequestSlot: ApprovalRequestSlot,
) {
    suspend fun encrypt(
        entry: KeyStore.Entry,
        storedKey: StoredKey,
        plaintext: ByteArray,
        spec: CipherSpec,
    ): CipherResult = when (spec) {
        is CipherSpec.Aes -> encryptAes(entry, storedKey, plaintext, spec)
        is CipherSpec.Rsa -> encryptRsa(entry, storedKey, plaintext, spec)
    }

    suspend fun decrypt(
        entry: KeyStore.Entry,
        storedKey: StoredKey,
        ciphertext: ByteArray,
        spec: CipherSpec,
        iv: ByteArray?,
    ): CipherResult = when (spec) {
        is CipherSpec.Aes -> decryptAes(entry, storedKey, ciphertext, spec, iv)
        is CipherSpec.Rsa -> decryptRsa(entry, storedKey, ciphertext, spec)
    }

    private suspend fun encryptAes(
        entry: KeyStore.Entry,
        storedKey: StoredKey,
        plaintext: ByteArray,
        spec: CipherSpec.Aes,
    ): CipherResult {
        if ((storedKey.purposes and KeyProperties.PURPOSE_ENCRYPT) == 0) {
            return CipherResult.BadRequest(400, "Key is not configured for encryption")
        }
        val secretKey = (entry as? KeyStore.SecretKeyEntry)?.secretKey
            ?: return CipherResult.BadRequest(400, "Key is not a secret key")
        val iv = if (spec.blockMode == KeyProperties.BLOCK_MODE_ECB) {
            null
        } else {
            ByteArray(aesIvLength(spec.blockMode)).also { SecureRandom().nextBytes(it) }
        }
        val parameterSpec = iv?.toCipherParameterSpec(spec.blockMode)

        if (!storedKey.userAuthenticationRequired) {
            val request = when (
                val created = approvalRequestSlot.createUserPresenceApprovalRequest(
                    storedKey,
                    KeyOperation.ENCRYPT,
                )
            ) {
                is ApprovalRequestCreationResult.Created -> created.request
                ApprovalRequestCreationResult.Busy -> return CipherResult.Busy
            }
            if (!request.awaitUserApproval()) return CipherResult.Denied

            val cipher = try {
                Cipher.getInstance(spec.transformation).apply {
                    applyInit(Cipher.ENCRYPT_MODE, secretKey, parameterSpec)
                }
            } catch (_: KeyPermanentlyInvalidatedException) {
                return CipherResult.KeyInvalidated
            } catch (_: InvalidAlgorithmParameterException) {
                return CipherResult.BadRequest(400, "Invalid cipher parameters")
            } catch (_: InvalidKeyException) {
                return CipherResult.BadRequest(400, "Key cannot be used for encryption")
            }
            return try {
                CipherResult.Success(cipher.doFinal(plaintext), iv)
            } catch (_: KeyPermanentlyInvalidatedException) {
                CipherResult.KeyInvalidated
            } catch (_: IllegalBlockSizeException) {
                CipherResult.BadRequest(400, "Plaintext length is invalid for this cipher")
            }
        }

        val cipher = try {
            Cipher.getInstance(spec.transformation).apply {
                applyInit(Cipher.ENCRYPT_MODE, secretKey, parameterSpec)
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            return CipherResult.KeyInvalidated
        } catch (_: InvalidAlgorithmParameterException) {
            return CipherResult.BadRequest(400, "Invalid cipher parameters")
        } catch (_: InvalidKeyException) {
            return CipherResult.BadRequest(400, "Key cannot be used for encryption")
        }
        val crypto = BiometricPrompt.CryptoObject(cipher)

        val request = when (
            val created = approvalRequestSlot.createUserAuthenticationApprovalRequest(
                storedKey,
                crypto,
                KeyOperation.ENCRYPT,
            )
        ) {
            is ApprovalRequestCreationResult.Created -> created.request
            ApprovalRequestCreationResult.Busy -> return CipherResult.Busy
        }
        val outcome = request.awaitAuthentication()
        val authenticatedCipher = when (outcome) {
            is AuthenticationOutcome.Success ->
                outcome.result.cryptoObject?.cipher
                    ?: throw IllegalStateException(
                        "CryptoObject cipher is null after successful authentication"
                    )
            AuthenticationOutcome.Denied -> return CipherResult.Denied
            is AuthenticationOutcome.Error -> return CipherResult.BadRequest(
                500,
                "Authentication failed (${outcome.code}): ${outcome.message}",
            )
        }

        return try {
            CipherResult.Success(authenticatedCipher.doFinal(plaintext), iv)
        } catch (_: KeyPermanentlyInvalidatedException) {
            CipherResult.KeyInvalidated
        } catch (_: IllegalBlockSizeException) {
            CipherResult.BadRequest(400, "Plaintext length is invalid for this cipher")
        }
    }

    private suspend fun decryptAes(
        entry: KeyStore.Entry,
        storedKey: StoredKey,
        ciphertext: ByteArray,
        spec: CipherSpec.Aes,
        iv: ByteArray?,
    ): CipherResult {
        if ((storedKey.purposes and KeyProperties.PURPOSE_DECRYPT) == 0) {
            return CipherResult.BadRequest(400, "Key is not configured for decryption")
        }
        val secretKey = (entry as? KeyStore.SecretKeyEntry)?.secretKey
            ?: return CipherResult.BadRequest(400, "Key is not a secret key")
        val parameterSpec = iv?.toCipherParameterSpec(spec.blockMode)

        if (!storedKey.userAuthenticationRequired) {
            val request = when (
                val created = approvalRequestSlot.createUserPresenceApprovalRequest(
                    storedKey,
                    KeyOperation.DECRYPT,
                )
            ) {
                is ApprovalRequestCreationResult.Created -> created.request
                ApprovalRequestCreationResult.Busy -> return CipherResult.Busy
            }
            if (!request.awaitUserApproval()) return CipherResult.Denied

            val cipher = try {
                Cipher.getInstance(spec.transformation).apply {
                    applyInit(Cipher.DECRYPT_MODE, secretKey, parameterSpec)
                }
            } catch (_: KeyPermanentlyInvalidatedException) {
                return CipherResult.KeyInvalidated
            } catch (_: InvalidAlgorithmParameterException) {
                return CipherResult.BadRequest(400, "Invalid cipher parameters")
            } catch (_: InvalidKeyException) {
                return CipherResult.BadRequest(400, "Key cannot be used for decryption")
            }
            return try {
                CipherResult.Success(cipher.doFinal(ciphertext), null)
            } catch (_: KeyPermanentlyInvalidatedException) {
                CipherResult.KeyInvalidated
            } catch (_: AEADBadTagException) {
                CipherResult.BadRequest(400, "Ciphertext authentication failed")
            } catch (_: BadPaddingException) {
                CipherResult.BadRequest(400, "Ciphertext cannot be decrypted with these parameters")
            } catch (_: IllegalBlockSizeException) {
                CipherResult.BadRequest(400, "Ciphertext length is invalid for this cipher")
            }
        }

        val cipher = try {
            Cipher.getInstance(spec.transformation).apply {
                applyInit(Cipher.DECRYPT_MODE, secretKey, parameterSpec)
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            return CipherResult.KeyInvalidated
        } catch (_: InvalidAlgorithmParameterException) {
            return CipherResult.BadRequest(400, "Invalid cipher parameters")
        } catch (_: InvalidKeyException) {
            return CipherResult.BadRequest(400, "Key cannot be used for decryption")
        }
        val crypto = BiometricPrompt.CryptoObject(cipher)

        val request = when (
            val created = approvalRequestSlot.createUserAuthenticationApprovalRequest(
                storedKey,
                crypto,
                KeyOperation.DECRYPT,
            )
        ) {
            is ApprovalRequestCreationResult.Created -> created.request
            ApprovalRequestCreationResult.Busy -> return CipherResult.Busy
        }
        val outcome = request.awaitAuthentication()
        val authenticatedCipher = when (outcome) {
            is AuthenticationOutcome.Success ->
                outcome.result.cryptoObject?.cipher
                    ?: throw IllegalStateException(
                        "CryptoObject cipher is null after successful authentication"
                    )
            AuthenticationOutcome.Denied -> return CipherResult.Denied
            is AuthenticationOutcome.Error -> return CipherResult.BadRequest(
                500,
                "Authentication failed (${outcome.code}): ${outcome.message}",
            )
        }

        return try {
            CipherResult.Success(authenticatedCipher.doFinal(ciphertext), null)
        } catch (_: KeyPermanentlyInvalidatedException) {
            CipherResult.KeyInvalidated
        } catch (_: AEADBadTagException) {
            CipherResult.BadRequest(400, "Ciphertext authentication failed")
        } catch (_: BadPaddingException) {
            CipherResult.BadRequest(400, "Ciphertext cannot be decrypted with these parameters")
        } catch (_: IllegalBlockSizeException) {
            CipherResult.BadRequest(400, "Ciphertext length is invalid for this cipher")
        }
    }

    private fun encryptRsa(
        entry: KeyStore.Entry,
        storedKey: StoredKey,
        plaintext: ByteArray,
        spec: CipherSpec.Rsa,
    ): CipherResult {
        if ((storedKey.purposes and KeyProperties.PURPOSE_ENCRYPT) == 0) {
            return CipherResult.BadRequest(400, "Key is not configured for encryption")
        }
        val privateKeyEntry = entry as? KeyStore.PrivateKeyEntry
            ?: return CipherResult.BadRequest(400, "Key is not a key pair")
        val publicKey = privateKeyEntry.certificate?.publicKey
            ?: error("Keystore entry '${storedKey.id}' has no public key")
        return try {
            val cipher = Cipher.getInstance(spec.transformation)
            cipher.init(Cipher.ENCRYPT_MODE, publicKey)
            CipherResult.Success(cipher.doFinal(plaintext), null)
        } catch (_: IllegalBlockSizeException) {
            CipherResult.BadRequest(400, "Plaintext is too long for this RSA key")
        } catch (_: InvalidKeyException) {
            CipherResult.BadRequest(400, "Key cannot be used for encryption")
        } catch (_: InvalidAlgorithmParameterException) {
            CipherResult.BadRequest(400, "Invalid cipher parameters")
        }
    }

    private suspend fun decryptRsa(
        entry: KeyStore.Entry,
        storedKey: StoredKey,
        ciphertext: ByteArray,
        spec: CipherSpec.Rsa,
    ): CipherResult {
        if ((storedKey.purposes and KeyProperties.PURPOSE_DECRYPT) == 0) {
            return CipherResult.BadRequest(400, "Key is not configured for decryption")
        }
        val privateKeyEntry = entry as? KeyStore.PrivateKeyEntry
            ?: return CipherResult.BadRequest(400, "Key is not a key pair")

        if (!storedKey.userAuthenticationRequired) {
            val request = when (
                val created = approvalRequestSlot.createUserPresenceApprovalRequest(
                    storedKey,
                    KeyOperation.DECRYPT,
                )
            ) {
                is ApprovalRequestCreationResult.Created -> created.request
                ApprovalRequestCreationResult.Busy -> return CipherResult.Busy
            }
            if (!request.awaitUserApproval()) return CipherResult.Denied

            val cipher = try {
                Cipher.getInstance(spec.transformation).apply {
                    init(Cipher.DECRYPT_MODE, privateKeyEntry.privateKey)
                }
            } catch (_: KeyPermanentlyInvalidatedException) {
                return CipherResult.KeyInvalidated
            } catch (_: InvalidAlgorithmParameterException) {
                return CipherResult.BadRequest(400, "Invalid cipher parameters")
            } catch (_: InvalidKeyException) {
                return CipherResult.BadRequest(400, "Key cannot be used for decryption")
            }
            return try {
                CipherResult.Success(cipher.doFinal(ciphertext), null)
            } catch (_: KeyPermanentlyInvalidatedException) {
                CipherResult.KeyInvalidated
            } catch (_: BadPaddingException) {
                CipherResult.BadRequest(400, "Ciphertext cannot be decrypted with this key")
            } catch (_: IllegalBlockSizeException) {
                CipherResult.BadRequest(400, "Ciphertext length is invalid for this key")
            }
        }

        val cipher = try {
            Cipher.getInstance(spec.transformation).apply {
                init(Cipher.DECRYPT_MODE, privateKeyEntry.privateKey)
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            return CipherResult.KeyInvalidated
        } catch (_: InvalidAlgorithmParameterException) {
            return CipherResult.BadRequest(400, "Invalid cipher parameters")
        } catch (_: InvalidKeyException) {
            return CipherResult.BadRequest(400, "Key cannot be used for decryption")
        }
        val crypto = BiometricPrompt.CryptoObject(cipher)

        val request = when (
            val created = approvalRequestSlot.createUserAuthenticationApprovalRequest(
                storedKey,
                crypto,
                KeyOperation.DECRYPT,
            )
        ) {
            is ApprovalRequestCreationResult.Created -> created.request
            ApprovalRequestCreationResult.Busy -> return CipherResult.Busy
        }
        val outcome = request.awaitAuthentication()
        val authenticatedCipher = when (outcome) {
            is AuthenticationOutcome.Success ->
                outcome.result.cryptoObject?.cipher
                    ?: throw IllegalStateException(
                        "CryptoObject cipher is null after successful authentication"
                    )
            AuthenticationOutcome.Denied -> return CipherResult.Denied
            is AuthenticationOutcome.Error -> return CipherResult.BadRequest(
                500,
                "Authentication failed (${outcome.code}): ${outcome.message}",
            )
        }

        return try {
            CipherResult.Success(authenticatedCipher.doFinal(ciphertext), null)
        } catch (_: KeyPermanentlyInvalidatedException) {
            CipherResult.KeyInvalidated
        } catch (_: BadPaddingException) {
            CipherResult.BadRequest(400, "Ciphertext cannot be decrypted with this key")
        } catch (_: IllegalBlockSizeException) {
            CipherResult.BadRequest(400, "Ciphertext length is invalid for this key")
        }
    }

    private fun aesIvLength(blockMode: String): Int = when (blockMode) {
        KeyProperties.BLOCK_MODE_GCM -> GCM_IV_LENGTH_BYTES
        else -> AES_BLOCK_SIZE_BYTES
    }

    private fun ByteArray.toCipherParameterSpec(blockMode: String): AlgorithmParameterSpec =
        when (blockMode) {
            KeyProperties.BLOCK_MODE_GCM -> GCMParameterSpec(GCM_TAG_LENGTH_BITS, this)
            else -> IvParameterSpec(this)
        }

    private fun Cipher.applyInit(mode: Int, key: SecretKey, parameterSpec: AlgorithmParameterSpec?) {
        if (parameterSpec != null) {
            init(mode, key, parameterSpec)
        } else {
            init(mode, key)
        }
    }

    private companion object {
        const val GCM_TAG_LENGTH_BITS = 128
        const val GCM_IV_LENGTH_BYTES = 12
        const val AES_BLOCK_SIZE_BYTES = 16
    }
}
