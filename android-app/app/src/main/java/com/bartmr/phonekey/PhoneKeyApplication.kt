package com.bartmr.phonekey

import android.app.Application
import androidx.biometric.BiometricPrompt
import com.bartmr.phonekey.approval.ApprovalRequest
import com.bartmr.phonekey.approval.ApprovalRequestCreationResult
import com.bartmr.phonekey.approval.UserAuthenticationApprovalRequest
import com.bartmr.phonekey.approval.UserPresenceApprovalRequest
import com.bartmr.phonekey.httpserver.PhoneKeyHttpServer
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.keys.StoredKey
import com.bartmr.phonekey.settings.SettingsRepository
import java.security.KeyStore

class PhoneKeyApplication : Application() {
    lateinit var repository: KeysRepository
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var httpServer: PhoneKeyHttpServer
        private set

    @Volatile
    var approvalRequest: ApprovalRequest? = null
        private set

    private val approvalRequestLock = Any()

    override fun onCreate() {
        super.onCreate()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
        repository = KeysRepository(applicationContext, keyStore)
        settings = SettingsRepository(applicationContext)
        val keystoreSigner = KeystoreSigner(
            createUserPresenceApprovalRequest = ::createUserPresenceApprovalRequest,
            createUserAuthenticationApprovalRequest = ::createUserAuthenticationApprovalRequest,
        )
        httpServer = PhoneKeyHttpServer(
            repository = repository,
            settings = settings,
            signer = keystoreSigner,
        )
        httpServer.start()
    }

    fun createUserPresenceApprovalRequest(
        storedKey: StoredKey,
    ): ApprovalRequestCreationResult<UserPresenceApprovalRequest> =
        register {
            UserPresenceApprovalRequest(
                context = applicationContext,
                storedKey = storedKey,
                onFinished = ::onRequestFinished,
            )
        }

    fun createUserAuthenticationApprovalRequest(
        storedKey: StoredKey,
        cryptoObject: BiometricPrompt.CryptoObject,
    ): ApprovalRequestCreationResult<UserAuthenticationApprovalRequest> =
        register {
            UserAuthenticationApprovalRequest(
                context = applicationContext,
                storedKey = storedKey,
                cryptoObject = cryptoObject,
                onFinished = ::onRequestFinished,
            )
        }

    private fun <T : ApprovalRequest> register(create: () -> T): ApprovalRequestCreationResult<T> =
        synchronized(approvalRequestLock) {
            if (approvalRequest != null) {
                ApprovalRequestCreationResult.Busy
            } else {
                ApprovalRequestCreationResult.Created(create().also { approvalRequest = it })
            }
        }

    private fun onRequestFinished(request: ApprovalRequest) {
        synchronized(approvalRequestLock) {
            if (approvalRequest === request) approvalRequest = null
        }
    }
}
