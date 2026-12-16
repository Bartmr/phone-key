package com.bartmr.phonekey

import android.app.Application
import com.bartmr.phonekey.approval.ApprovalRequestSlot
import com.bartmr.phonekey.httpserver.PhoneKeyHttpServer
import com.bartmr.phonekey.keys.KeystoreCipher
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.settings.SettingsRepository
import java.security.KeyStore

class PhoneKeyApplication : Application() {
    lateinit var repository: KeysRepository
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var httpServer: PhoneKeyHttpServer
        private set
    lateinit var approvalRequestSlot: ApprovalRequestSlot
        private set

    override fun onCreate() {
        super.onCreate()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
        repository = KeysRepository(applicationContext, keyStore)
        settings = SettingsRepository(applicationContext)
        approvalRequestSlot = ApprovalRequestSlot(applicationContext)
        val keystoreSigner = KeystoreSigner(approvalRequestSlot)
        val keystoreCipher = KeystoreCipher(approvalRequestSlot)
        httpServer = PhoneKeyHttpServer(
            repository = repository,
            settings = settings,
            signer = keystoreSigner,
            cipher = keystoreCipher,
        )
        httpServer.start()
    }
}
