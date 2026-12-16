package com.bartmr.phonekey.httpserver

import android.util.Base64
import com.bartmr.phonekey.keys.KeysRepository
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import java.security.KeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

class KeysHttpHandler(
    private val repository: KeysRepository,
) {
    suspend fun handleListKeys(call: ApplicationCall) {
        val keys = withContext(Dispatchers.IO) {
            repository.getAllStoredKeys().map { storedKey ->
                KeyEntryResponse(
                    id = storedKey.id,
                    name = storedKey.name,
                    algorithm = storedKey.algorithm,
                    keySize = storedKey.keySize,
                    purposes = storedKey.purposes,
                    digests = storedKey.digests,
                    signaturePaddings = storedKey.signaturePaddings,
                    encryptionPaddings = storedKey.encryptionPaddings,
                    blockModes = storedKey.blockModes,
                    publicKeyBase64 = (repository.getKeyStoreEntry(storedKey.id) as? KeyStore.PrivateKeyEntry)
                        ?.let { entry ->
                            val encoded = entry.certificate?.publicKey?.encoded
                                ?: error("Keystore entry '${storedKey.id}' has no public key")
                            Base64.encodeToString(encoded, Base64.NO_WRAP)
                        },
                )
            }
        }

        call.respond(ListKeysResponse(keys = keys))
    }
}

@Serializable
data class ListKeysResponse(
    val keys: List<KeyEntryResponse>,
)

@Serializable
data class KeyEntryResponse(
    val id: String,
    val name: String,
    val algorithm: String,
    val keySize: Int,
    val purposes: Int,
    val digests: List<String>,
    val signaturePaddings: List<String>,
    val encryptionPaddings: List<String>,
    val blockModes: List<String>,
    val publicKeyBase64: String?,
)
