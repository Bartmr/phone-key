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
import com.bartmr.phonekey.approval.ui.UserAuthenticationApprovalScreen
import com.bartmr.phonekey.approval.ui.UserPresenceApprovalScreen
import com.bartmr.phonekey.ui.theme.PhoneKeyTheme

class ApprovalActivity : FragmentActivity() {

    private var pendingRequest: ApprovalRequest? = null
    private var biometricPromptShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The request id is the only way to find the pending approval request, so a missing extra is a
        // programming error: crash instead of showing a screen that cannot act on anything.
        val requestId = requireNotNull(intent.getStringExtra(EXTRA_REQUEST_ID)) {
            "ApprovalActivity was launched without '$EXTRA_REQUEST_ID'"
        }
        // If the request is no longer pending (it timed out or was already answered) there is
        // nothing to approve, so close immediately rather than showing an unresponsive UI.
        val approvalRequest = (application as PhoneKeyApplication).approvalRequestSlot.approvalRequest
            ?.takeIf { it.id == requestId }
            ?: run {
                finish()
                return
            }
        pendingRequest = approvalRequest
        // Dismiss the notification as soon as the screen is opened, before the user acts.
        when (approvalRequest) {
            is UserPresenceApprovalRequest -> approvalRequest.dismissNotification()
            is UserAuthenticationApprovalRequest -> approvalRequest.dismissNotification()
        }

        enableEdgeToEdge()
        setContent {
            PhoneKeyTheme {
                when (approvalRequest) {
                    is UserPresenceApprovalRequest -> UserPresenceApprovalScreen(
                        keyName = approvalRequest.storedKey.name,
                        operation = approvalRequest.operation,
                        onApprove = {
                            approvalRequest.approve()
                            finish()
                        },
                        onDeny = {
                            approvalRequest.deny()
                            finish()
                        },
                    )
                    is UserAuthenticationApprovalRequest -> UserAuthenticationApprovalScreen(
                        keyName = approvalRequest.storedKey.name,
                        operation = approvalRequest.operation,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // BiometricPrompt.authenticate() must be invoked while the activity is resumed; calling
        // it in onCreate can fail to display the prompt or throw on some API levels. Authentication
        // requests carry a CryptoObject, so prompting here unlocks it and lets the signature
        // proceed. Approval-only requests are answered directly on screen instead.
        val request = pendingRequest as? UserAuthenticationApprovalRequest ?: return

        if (biometricPromptShown) return
        biometricPromptShown = true

        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult,
                ) {
                    request.completeAuthentication(result)
                    finish()
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) {
                    val canceled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                            errorCode == BiometricPrompt.ERROR_CANCELED
                    if (canceled) {
                        request.deny()
                    } else {
                        Log.e(TAG, "Authentication failed ($errorCode): $errString")
                        request.failAuthentication(errorCode, errString.toString())
                    }
                    finish()
                }
            },
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(
                "${KeyOperationText.of(request.operation).displayVerb} with key " +
                        "\"${request.storedKey.name}\""
            )
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG
                        or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()

        prompt.authenticate(promptInfo, request.cryptoObject)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Leaving this screen without responding (back press, task removal) counts as a denial,
        // so the pending request is released instead of waiting for its timeout. Rotation also
        // destroys the activity but recreates it, so it must not deny the request.
        if (isChangingConfigurations) return
        when (val request = pendingRequest) {
            is UserPresenceApprovalRequest -> request.deny()
            is UserAuthenticationApprovalRequest -> request.deny()
            null -> Unit
        }
    }



    companion object {
        private const val TAG = "ApprovalActivity"
        const val EXTRA_REQUEST_ID = "com.bartmr.phonekey.approval.request_id"
    }
}
