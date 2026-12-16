package com.bartmr.phonekey.httpserver

import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.bartmr.phonekey.keys.CipherResult
import com.bartmr.phonekey.keys.CipherSpec
import com.bartmr.phonekey.keys.KeystoreCipher
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.keys.StoredKey
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CipherHttpHandler(
    private val repository: KeysRepository,
    private val cipher: KeystoreCipher,
) {
    suspend fun handleEncrypt(call: ApplicationCall) {
        val keyId = call.parameters["id"]
        if (keyId.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest)
            return
        }

        val plaintext = call.receive<ByteArray>()
        val (entry, storedKey) = withContext(Dispatchers.IO) {
            repository.getKeyStoreEntry(keyId) to repository.getStoredKeyOrNull(keyId)
        }
        if (entry == null || storedKey == null) {
            Log.w(TAG, "Key not found: $keyId")
            call.respond(HttpStatusCode.NotFound)
            return
        }
        val spec = when (
            val resolved = resolveCipherSpec(
                storedKey = storedKey,
                operation = "encryption",
                blockMode = call.request.queryParameters["blockMode"],
                padding = call.request.queryParameters["padding"],
                digest = call.request.queryParameters["digest"],
            )
        ) {
            is ParameterResolution.Ok -> resolved.value
            is ParameterResolution.Invalid -> {
                Log.w(TAG, "Invalid encryption parameters for '$keyId': ${resolved.message}")
                call.respond(HttpStatusCode.BadRequest)
                return
            }
        }
        val result = cipher.encrypt(
            entry = entry,
            storedKey = storedKey,
            plaintext = plaintext,
            spec = spec,
        )
        when (result) {
            is CipherResult.Success -> {
                result.iv?.let { iv ->
                    call.response.header("X-IV", Base64.encodeToString(iv, Base64.NO_WRAP))
                }
                call.respondBytes(result.bytes, ContentType.Application.OctetStream)
            }

            is CipherResult.Denied -> {
                Log.i(TAG, "Encryption denied by user for '$keyId'")
                call.respond(HttpStatusCode.Forbidden)
            }

            is CipherResult.Busy -> {
                call.respond(HttpStatusCode.Conflict)
            }

            is CipherResult.KeyInvalidated -> {
                Log.e(TAG, "Key '$keyId' is permanently invalidated")
                call.respond(HttpStatusCode.Gone)
            }

            is CipherResult.BadRequest -> {
                Log.e(TAG, "Encryption failed for '$keyId': ${result.message}")
                call.respond(HttpStatusCode.fromValue(result.code))
            }
        }
    }

    suspend fun handleDecrypt(call: ApplicationCall) {
        val keyId = call.parameters["id"]
        if (keyId.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest)
            return
        }

        val ivParam = call.request.queryParameters["iv"]
        val iv = if (ivParam == null) {
            null
        } else {
            try {
                Base64.decode(ivParam, Base64.DEFAULT)
            } catch (_: IllegalArgumentException) {
                Log.w(TAG, "Invalid Base64 in 'iv' parameter for '$keyId'")
                call.respond(HttpStatusCode.BadRequest)
                return
            }
        }

        val ciphertext = call.receive<ByteArray>()

        val (entry, storedKey) = withContext(Dispatchers.IO) {
            repository.getKeyStoreEntry(keyId) to repository.getStoredKeyOrNull(keyId)
        }
        if (entry == null || storedKey == null) {
            Log.w(TAG, "Key not found: $keyId")
            call.respond(HttpStatusCode.NotFound)
            return
        }

        val spec = when (
            val resolved = resolveCipherSpec(
                storedKey = storedKey,
                operation = "decryption",
                blockMode = call.request.queryParameters["blockMode"],
                padding = call.request.queryParameters["padding"],
                digest = call.request.queryParameters["digest"],
            )
        ) {
            is ParameterResolution.Ok -> resolved.value
            is ParameterResolution.Invalid -> {
                Log.w(TAG, "Invalid decryption parameters for '$keyId': ${resolved.message}")
                call.respond(HttpStatusCode.BadRequest)
                return
            }
        }
        val ivError = validateIv(spec, iv)
        if (ivError != null) {
            Log.w(TAG, "Invalid decryption IV for '$keyId': $ivError")
            call.respond(HttpStatusCode.BadRequest)
            return
        }
        val result = cipher.decrypt(
            entry = entry,
            storedKey = storedKey,
            ciphertext = ciphertext,
            spec = spec,
            iv = iv,
        )
        when (result) {
            is CipherResult.Success -> {
                result.iv?.let { iv ->
                    call.response.header("X-IV", Base64.encodeToString(iv, Base64.NO_WRAP))
                }
                call.respondBytes(result.bytes, ContentType.Application.OctetStream)
            }

            is CipherResult.Denied -> {
                Log.i(TAG, "Decryption denied by user for '$keyId'")
                call.respond(HttpStatusCode.Forbidden)
            }

            is CipherResult.Busy -> {
                call.respond(HttpStatusCode.Conflict)
            }

            is CipherResult.KeyInvalidated -> {
                Log.e(TAG, "Key '$keyId' is permanently invalidated")
                call.respond(HttpStatusCode.Gone)
            }

            is CipherResult.BadRequest -> {
                Log.e(TAG, "Decryption failed for '$keyId': ${result.message}")
                call.respond(HttpStatusCode.fromValue(result.code))
            }
        }
    }

    private sealed interface ParameterResolution<out T> {
        data class Ok<T>(val value: T) : ParameterResolution<T>
        data class Invalid(val message: String) : ParameterResolution<Nothing>
    }

    private fun resolveCipherSpec(
        storedKey: StoredKey,
        operation: String,
        blockMode: String?,
        padding: String?,
        digest: String?,
    ): ParameterResolution<CipherSpec> = when (storedKey.algorithm) {
        KeyProperties.KEY_ALGORITHM_AES ->
            resolveAesSpec(storedKey, blockMode, padding, digest)

        KeyProperties.KEY_ALGORITHM_RSA ->
            resolveRsaSpec(storedKey, blockMode, padding, digest)

        else -> ParameterResolution.Invalid(
            "Algorithm '${storedKey.algorithm}' does not support $operation",
        )
    }

    private fun resolveAesSpec(
        storedKey: StoredKey,
        blockMode: String?,
        padding: String?,
        digest: String?,
    ): ParameterResolution<CipherSpec> {
        if (digest != null) {
            return ParameterResolution.Invalid("The 'digest' parameter is only valid for RSA OAEP")
        }
        if (storedKey.blockModes.isEmpty()) {
            return ParameterResolution.Invalid("Key has no block modes configured")
        }
        val mode = blockMode
            ?: AES_MODE_PREFERENCE.firstOrNull { it in storedKey.blockModes }
            ?: return ParameterResolution.Invalid("Key has no supported block mode")
        if (mode !in storedKey.blockModes) {
            return ParameterResolution.Invalid("Block mode '$mode' is not allowed for this key")
        }
        if (storedKey.encryptionPaddings.isEmpty()) {
            return ParameterResolution.Invalid("Key has no encryption paddings configured")
        }
        val chosenPadding = padding ?: defaultPadding(mode, storedKey.encryptionPaddings)
            ?: return ParameterResolution.Invalid(
                "No valid encryption padding configured for block mode '$mode'",
            )
        if (chosenPadding !in storedKey.encryptionPaddings) {
            return ParameterResolution.Invalid("Padding '$chosenPadding' is not allowed for this key")
        }
        if (!isValidAesCombination(mode, chosenPadding)) {
            return ParameterResolution.Invalid(
                "Block mode '$mode' cannot be used with padding '$chosenPadding'",
            )
        }
        return ParameterResolution.Ok(CipherSpec.Aes("AES/$mode/$chosenPadding", mode))
    }

    private fun resolveRsaSpec(
        storedKey: StoredKey,
        blockMode: String?,
        padding: String?,
        digest: String?,
    ): ParameterResolution<CipherSpec> {
        if (blockMode != null && blockMode != KeyProperties.BLOCK_MODE_ECB) {
            return ParameterResolution.Invalid("Block mode '$blockMode' is not supported for RSA")
        }
        if (storedKey.encryptionPaddings.isEmpty()) {
            return ParameterResolution.Invalid("Key has no encryption paddings configured")
        }
        val chosenPadding = padding ?: when {
            KeyProperties.ENCRYPTION_PADDING_RSA_OAEP in storedKey.encryptionPaddings ->
                KeyProperties.ENCRYPTION_PADDING_RSA_OAEP

            KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1 in storedKey.encryptionPaddings ->
                KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1

            else -> null
        } ?: return ParameterResolution.Invalid("Key has no supported encryption padding")
        if (chosenPadding !in storedKey.encryptionPaddings) {
            return ParameterResolution.Invalid("Padding '$chosenPadding' is not allowed for this key")
        }
        return when (chosenPadding) {
            KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1 -> {
                if (digest != null) {
                    ParameterResolution.Invalid("The 'digest' parameter is only valid for RSA OAEP")
                } else {
                    ParameterResolution.Ok(CipherSpec.Rsa("RSA/ECB/PKCS1Padding"))
                }
            }

            KeyProperties.ENCRYPTION_PADDING_RSA_OAEP -> {
                val allowedDigests = storedKey.digests
                if (allowedDigests.isNotEmpty() && digest != null && digest !in allowedDigests) {
                    return ParameterResolution.Invalid(
                        "Digest '$digest' is not allowed for this key",
                    )
                }
                val chosenDigest = digest ?: when {
                    allowedDigests.isEmpty() -> KeyProperties.DIGEST_SHA256
                    KeyProperties.DIGEST_SHA256 in allowedDigests -> KeyProperties.DIGEST_SHA256
                    else -> allowedDigests.first()
                }
                if (allowedDigests.isNotEmpty() && chosenDigest !in allowedDigests) {
                    return ParameterResolution.Invalid(
                        "Digest '$chosenDigest' is not allowed for this key",
                    )
                }
                val jcaDigest = OAEP_DIGESTS[chosenDigest]
                    ?: return ParameterResolution.Invalid(
                        "Digest '$chosenDigest' is not supported for RSA OAEP",
                    )
                ParameterResolution.Ok(
                    CipherSpec.Rsa("RSA/ECB/OAEPWith${jcaDigest}AndMGF1Padding"),
                )
            }

            else -> ParameterResolution.Invalid("Padding '$chosenPadding' is not supported for RSA")
        }
    }

    private fun defaultPadding(mode: String, allowed: List<String>): String? = when (mode) {
        KeyProperties.BLOCK_MODE_GCM, KeyProperties.BLOCK_MODE_CTR ->
            KeyProperties.ENCRYPTION_PADDING_NONE.takeIf { it in allowed }

        KeyProperties.BLOCK_MODE_CBC, KeyProperties.BLOCK_MODE_ECB ->
            KeyProperties.ENCRYPTION_PADDING_PKCS7.takeIf { it in allowed }
                ?: KeyProperties.ENCRYPTION_PADDING_NONE.takeIf { it in allowed }

        else -> null
    }

    private fun isValidAesCombination(mode: String, padding: String): Boolean = when (mode) {
        KeyProperties.BLOCK_MODE_GCM, KeyProperties.BLOCK_MODE_CTR ->
            padding == KeyProperties.ENCRYPTION_PADDING_NONE

        KeyProperties.BLOCK_MODE_CBC, KeyProperties.BLOCK_MODE_ECB ->
            padding == KeyProperties.ENCRYPTION_PADDING_NONE ||
                    padding == KeyProperties.ENCRYPTION_PADDING_PKCS7

        else -> false
    }

    private fun validateIv(spec: CipherSpec, iv: ByteArray?): String? = when (spec) {
        is CipherSpec.Aes -> if (spec.blockMode == KeyProperties.BLOCK_MODE_ECB) {
            if (iv != null) "The 'iv' parameter is not used with ECB" else null
        } else {
            if (iv == null) {
                "Missing 'iv' parameter for ${spec.blockMode}"
            } else {
                val expected = aesIvLength(spec.blockMode)
                if (iv.size != expected) {
                    "IV must be $expected bytes for ${spec.blockMode}"
                } else {
                    null
                }
            }
        }

        is CipherSpec.Rsa -> if (iv != null) "The 'iv' parameter is not used with RSA" else null
    }

    private fun aesIvLength(blockMode: String): Int = when (blockMode) {
        KeyProperties.BLOCK_MODE_GCM -> GCM_IV_LENGTH_BYTES
        else -> AES_BLOCK_SIZE_BYTES
    }

    companion object {
        private const val TAG = "PhoneKeyServer"
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val AES_BLOCK_SIZE_BYTES = 16

        private val AES_MODE_PREFERENCE = listOf(
            KeyProperties.BLOCK_MODE_GCM,
            KeyProperties.BLOCK_MODE_CBC,
            KeyProperties.BLOCK_MODE_CTR,
            KeyProperties.BLOCK_MODE_ECB,
        )

        private val OAEP_DIGESTS = mapOf(
            KeyProperties.DIGEST_SHA1 to "SHA-1",
            KeyProperties.DIGEST_SHA256 to "SHA-256",
            KeyProperties.DIGEST_SHA384 to "SHA-384",
            KeyProperties.DIGEST_SHA512 to "SHA-512",
            "SHA-224" to "SHA-224",
        )
    }
}
