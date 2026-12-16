package com.bartmr.phonekey.httpserver

import android.util.Log
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.keys.SignResult
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import java.security.KeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SignHttpHandler(
    private val repository: KeysRepository,
    private val signer: KeystoreSigner,
) {
    suspend fun handleSign(call: ApplicationCall) {
        val keyId = call.parameters["id"]
        if (keyId.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest)
            return
        }

        val data = call.receive<ByteArray>()

        val entry = withContext(Dispatchers.IO) {
            repository.getKeyStoreEntry(keyId)
        }
        if (entry == null) {
            Log.w(TAG, "Key not found: $keyId")
            call.respond(HttpStatusCode.NotFound)
            return
        }

        val privateKeyEntry = entry as? KeyStore.PrivateKeyEntry
        if (privateKeyEntry == null) {
            Log.w(TAG, "Key '$keyId' is not a PrivateKeyEntry")
            call.respond(HttpStatusCode.BadRequest)
            return
        }

        val storedKey = withContext(Dispatchers.IO) {
            repository.getStoredKey(keyId)
        }
        val algorithm = KeystoreSigner.deriveAlgorithm(storedKey)

        val result = signer.sign(privateKeyEntry.privateKey, data, algorithm, storedKey)

        when (result) {
            is SignResult.Success -> {
                call.respondBytes(result.signature, ContentType.Application.OctetStream)
            }

            is SignResult.Denied -> {
                Log.i(TAG, "Signing denied by user for '$keyId'")
                call.respond(HttpStatusCode.Forbidden)
            }

            is SignResult.Busy -> {
                call.respond(HttpStatusCode.Conflict)
            }

            is SignResult.KeyInvalidated -> {
                Log.e(TAG, "Key '$keyId' is permanently invalidated")
                call.respond(HttpStatusCode.Gone)
            }

            is SignResult.Error -> {
                Log.e(TAG, "Signing failed for '$keyId': ${result.message}")
                call.respond(HttpStatusCode.InternalServerError)
            }
        }
    }

    companion object {
        private const val TAG = "PhoneKeyServer"
    }
}
