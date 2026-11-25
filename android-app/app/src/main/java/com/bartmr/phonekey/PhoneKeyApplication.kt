package com.bartmr.phonekey

import android.app.Application
import com.bartmr.phonekey.approval.ApprovalCenter
import com.bartmr.phonekey.httpserver.PhoneKeyHttpServer
import com.bartmr.phonekey.keys.CommandLock
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
import com.bartmr.phonekey.settings.AppSettings
import java.security.KeyStore

class PhoneKeyApplication : Application() {
    lateinit var repository: KeysRepository
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var httpServer: PhoneKeyHttpServer
        private set
    lateinit var approvalCenter: ApprovalCenter
        private set

    override fun onCreate() {
        super.onCreate()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
        repository = KeysRepository(applicationContext, keyStore)
        settings = AppSettings(applicationContext)
        val commandLock = CommandLock()
        approvalCenter = ApprovalCenter(applicationContext)
        val keystoreSigner = KeystoreSigner(approvalCenter)
        httpServer = PhoneKeyHttpServer(
            repository = repository,
            settings = settings,
            signer = keystoreSigner,
            commandLock = commandLock,
        )
        httpServer.start()
    }
}
