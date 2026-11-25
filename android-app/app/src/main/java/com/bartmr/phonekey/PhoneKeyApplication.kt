package com.bartmr.phonekey

import android.app.Application
import com.bartmr.phonekey.approval.ApprovalCoordinator
import com.bartmr.phonekey.approval.ApprovalNotifier
import com.bartmr.phonekey.approval.ApprovalRequests
import com.bartmr.phonekey.httpserver.PhoneKeyHttpServer
import com.bartmr.phonekey.keys.KeystoreSigner
import com.bartmr.phonekey.keys.KeysRepository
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
    lateinit var approvalCoordinator: ApprovalCoordinator
        private set

    override fun onCreate() {
        super.onCreate()

        val keyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
        repository = KeysRepository(applicationContext, keyStore)
        settings = AppSettings(applicationContext)
        val commandMutex = Mutex()
        val approvalRequests = ApprovalRequests()
        val approvalNotifier = ApprovalNotifier(applicationContext) { requestId ->
            approvalRequests.respond(requestId, approved = false)
        }
        approvalCoordinator = ApprovalCoordinator(approvalRequests, approvalNotifier)
        val keystoreSigner = KeystoreSigner(approvalCoordinator)
        httpServer = PhoneKeyHttpServer(
            repository = repository,
            settings = settings,
            signer = keystoreSigner,
            commandMutex = commandMutex,
        )
        httpServer.start()
    }
}
