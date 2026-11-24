package com.bartmr.phonekey.approval

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
        approvalCenter.markOpened(requestId)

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

@Composable
private fun ApprovalScreen(
    keyName: String,
    needsAuthentication: Boolean,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    Scaffold { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Approve signing",
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = if (needsAuthentication) {
                    "Authenticate to allow signing with \"$keyName\"."
                } else {
                    "Allow this request to sign with \"$keyName\"?"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!needsAuthentication) {
                Spacer(Modifier.height(32.dp))
                Button(
                    onClick = onApprove,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Approve")
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onDeny,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        disabledContainerColor = ButtonDefaults.buttonColors().disabledContainerColor,
                        disabledContentColor = ButtonDefaults.buttonColors().disabledContentColor,
                    ),
                ) {
                    Text("Deny")
                }
            }
        }
    }
}
