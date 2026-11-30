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

    private var approvalRequest: ApprovalRequest? = null
    private var biometricPromptShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The request id is the only way to find the pending approval, so a missing extra is a
        // programming error: crash instead of showing a screen that cannot act on anything.
        val requestId = requireNotNull(intent.getStringExtra(EXTRA_REQUEST_ID)) {
            "ApprovalActivity was launched without '$EXTRA_REQUEST_ID'"
        }
        // If the request is no longer pending (it timed out or was already answered) there is
        // nothing to approve, so close immediately rather than showing an unresponsive UI.
        val request = (application as PhoneKeyApplication).approvalRequest
            ?.takeIf { it.id == requestId }
            ?: run {
                finish()
                return
            }
        approvalRequest = request
        // Dismiss the notification as soon as the screen is opened, before the user acts.
        request.dismissNotification()

        enableEdgeToEdge()
        // Render the approval UI; the two actions resolve the pending request and then close.
        setContent {
            PhoneKeyTheme {
                ApprovalScreen(
                    keyName = request.storedKey.name,
                    needsAuthentication = request.cryptoObject != null,
                    onApprove = {
                        request.respond(approved = true)
                        finish()
                    },
                    onDeny = {
                        request.respond(approved = false)
                        finish()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // BiometricPrompt.authenticate() must be invoked while the activity is resumed; calling
        // it in onCreate can fail to display the prompt or throw on some API levels. When the
        // key requires authentication, the stored request already carries a CryptoObject;
        // prompting here unlocks it so the signature can proceed. Without one, the in-app approval
        // action is enough.
        val request = approvalRequest ?: return
        if (biometricPromptShown) return
        val cryptoObject = request.cryptoObject ?: return
        biometricPromptShown = true
        showBiometricPrompt(request, cryptoObject)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Leaving this screen without responding (back press, task removal) counts as a denial,
        // so the pending request is released instead of waiting for its timeout. Rotation also
        // destroys the activity but recreates it, so it must not deny the request.
        if (!isChangingConfigurations) {
            approvalRequest?.respond(approved = false)
        }
    }

    private fun showBiometricPrompt(
        request: ApprovalRequest,
        cryptoObject: BiometricPrompt.CryptoObject,
    ) {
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
                        request.respond(approved = false)
                    } else {
                        Log.e(TAG, "Authentication failed ($errorCode): $errString")
                        request.failAuthentication(errorCode, errString.toString())
                    }
                    finish()
                }
            },
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Sign with key \"${request.storedKey.name}\"")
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
