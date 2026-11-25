package com.bartmr.phonekey.approval

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.bartmr.phonekey.PhoneKeyApplication
import com.bartmr.phonekey.ui.theme.PhoneKeyTheme

class ApprovalActivity : FragmentActivity() {

    private val approvalCenter: ApprovalCenter
        get() = (application as PhoneKeyApplication).approvalCenter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val requestId = requireNotNull(intent.getStringExtra(EXTRA_REQUEST_ID)) {
            "ApprovalActivity was launched without '$EXTRA_REQUEST_ID'"
        }
        val pending = approvalCenter.getPending(requestId) ?: run {
            finish()
            return
        }
        approvalCenter.dismissNotification(requestId)

        enableEdgeToEdge()
        setContent {
            PhoneKeyTheme {
                ApprovalScreen(
                    keyName = pending.storedKey.name,
                    needsAuthentication = pending.cryptoObject != null,
                    onApprove = {
                        approvalCenter.respond(requestId, approved = true)
                        finish()
                    },
                    onDeny = {
                        approvalCenter.respond(requestId, approved = false)
                        finish()
                    },
                )
            }
        }

        pending.cryptoObject?.let { cryptoObject ->
            showBiometricPrompt(requestId, pending, cryptoObject)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) {
            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
            approvalCenter.respond(requestId, approved = false)
        }
    }

    private fun showBiometricPrompt(
        requestId: String,
        pending: PendingApproval,
        cryptoObject: BiometricPrompt.CryptoObject,
    ) {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult,
                ) {
                    approvalCenter.completeAuthentication(requestId, result)
                    finish()
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) {
                    val canceled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (canceled) {
                        approvalCenter.respond(requestId, approved = false)
                    } else {
                        approvalCenter.failAuthentication(requestId, errorCode, errString.toString())
                    }
                    finish()
                }
            },
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Sign with key \"${pending.storedKey.name}\"")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG
                    or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()

        prompt.authenticate(promptInfo, cryptoObject)
    }

    companion object {
        const val EXTRA_REQUEST_ID = "com.bartmr.phonekey.approval.request_id"
    }
}
