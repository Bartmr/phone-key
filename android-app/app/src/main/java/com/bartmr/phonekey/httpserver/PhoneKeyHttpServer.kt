package com.bartmr.phonekey.httpserver

import android.util.Log
import com.bartmr.phonekey.keys.KeystoreCipher
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.settings.SettingsRepository
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

class PhoneKeyHttpServer(
    private val repository: KeysRepository,
    private val settings: SettingsRepository,
    private val signer: KeystoreSigner,
    private val cipher: KeystoreCipher,
) {
    private val keysHandler = KeysHttpHandler(repository)
    private val signHandler = SignHttpHandler(repository, signer)
    private val cipherHandler = CipherHttpHandler(repository, cipher)
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var runningPort: Int? = null

    fun start() {
        if (engine != null) return

        val port = settings.serverPort
        val server = createServer(port)
        server.start(wait = false)
        engine = server
        runningPort = port

        Log.i(TAG, "Listening on http://$HOST:$port")
    }

    fun stop() {
        val running = engine ?: return
        engine = null
        runningPort = null
        running.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
        Log.i(TAG, "Stopped")
    }

    fun restart(): Boolean {
        val port = settings.serverPort
        if (engine != null && port == runningPort) return true

        if (engine != null) {
            Log.i(TAG, "Restarting server on port $port")
            stop()
        }

            start()
        return true
    }

    private fun createServer(
        port: Int,
    ): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> =
        embeddedServer(
            CIO,
            port = port,
            host = HOST,
        ) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
            routing {
                get("/keys") { keysHandler.handleListKeys(call) }
                post("/keys/{id}/sign") { signHandler.handleSign(call) }
                post("/keys/{id}/encrypt") { cipherHandler.handleEncrypt(call) }
                post("/keys/{id}/decrypt") { cipherHandler.handleDecrypt(call) }
            }
        }

    companion object {
        private const val TAG = "PhoneKeyServer"
        private const val HOST = "127.0.0.1"
    }
}
