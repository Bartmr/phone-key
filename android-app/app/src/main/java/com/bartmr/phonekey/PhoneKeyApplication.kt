package com.bartmr.phonekey

import android.app.Application
import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.approval.ApprovalRequest
import com.bartmr.phonekey.httpserver.PhoneKeyHttpServer
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.keys.StoredKey
import com.bartmr.phonekey.settings.AppSettings
import kotlinx.coroutines.sync.Mutex
import java.security.KeyStore

class PhoneKeyApplication : Application() {
    lateinit var repository: KeysRepository
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var httpServer: PhoneKeyHttpServer
        private set
    var approvalRequest: ApprovalRequest? = null
        private set

    override fun onCreate() {
        super.onCreate()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
        repository = KeysRepository(applicationContext, keyStore)
        settings = AppSettings(applicationContext)
        val commandMutex = Mutex()
        val keystoreSigner = KeystoreSigner(::createApprovalRequest)
        httpServer = PhoneKeyHttpServer(
            repository = repository,
            settings = settings,
            signer = keystoreSigner,
            commandMutex = commandMutex,
        )
        httpServer.start()
    }

    fun createApprovalRequest(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject?,
    ): ApprovalRequest {
        check(approvalRequest == null) { "An approval request is already pending" }
        return ApprovalRequest(
            context = applicationContext,
            storedKey = storedKey,
            cryptoObject = cryptoObject,
            onFinished = { finished ->
                if (approvalRequest === finished) approvalRequest = null
            },
        ).also { approvalRequest = it }
    }
}
