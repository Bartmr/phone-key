package com.bartmr.phonekey.approval

import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.bartmr.phonekey.PhoneKeyApplication
import com.bartmr.phonekey.ui.theme.PhoneKeyTheme

class ApprovalActivity : FragmentActivity() {

    private val approvalCoordinator: ApprovalCoordinator
        get() = (application as PhoneKeyApplication).approvalCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The request id is the only way to find the pending approval, so a missing extra is a
        // programming error: crash instead of showing a screen that cannot act on anything.
        val requestId = requireNotNull(intent.getStringExtra(EXTRA_REQUEST_ID)) {
            "ApprovalActivity was launched without '$EXTRA_REQUEST_ID'"
        }
        // Dismiss the notification as soon as the screen is opened. This happens before the
        // pending lookup so a request that already expired still clears its stale notification
        // instead of leaving it behind after we finish below.
        approvalCoordinator.dismissNotification(requestId)
        // If the request is no longer pending (it timed out or was already answered) there is
        // nothing to approve, so close immediately rather than showing an unresponsive UI.
        val pending = approvalCoordinator.getPending(requestId) ?: run {
            finish()
            return
        }

        enableEdgeToEdge()
        // Render the approval UI; the two actions resolve the pending request and then close.
        setContent {
            PhoneKeyTheme {
                ApprovalScreen(
                    keyName = pending.storedKey.name,
                    needsAuthentication = pending.cryptoObject != null,
                    onApprove = {
                        approvalCoordinator.respond(requestId, approved = true)
                        finish()
                    },
                    onDeny = {
                        approvalCoordinator.respond(requestId, approved = false)
                        finish()
                    },
                )
            }
        }

        // When the key requires authentication, the stored request already carries a
        // CryptoObject; prompting here unlocks it so the signature can proceed. Without one,
        // the in-app approve action is enough.
        pending.cryptoObject?.let { cryptoObject ->
            showBiometricPrompt(requestId, pending, cryptoObject)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Leaving this screen without responding (back press, task removal) counts as a denial,
        // so the pending request is released instead of waiting for its timeout. Rotation also
        // destroys the activity but recreates it, so it must not deny the request.
        if (!isChangingConfigurations) {
            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
            approvalCoordinator.respond(requestId, approved = false)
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
                    approvalCoordinator.completeAuthentication(requestId, result)
                    finish()
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) {
                    val canceled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (canceled) {
                        approvalCoordinator.respond(requestId, approved = false)
                    } else {
                        Log.e(TAG, "Authentication failed ($errorCode): $errString")
                        approvalCoordinator.failAuthentication(requestId, errorCode, errString.toString())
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
        private const val TAG = "ApprovalActivity"
        const val EXTRA_REQUEST_ID = "com.bartmr.phonekey.approval.request_id"
    }
}
