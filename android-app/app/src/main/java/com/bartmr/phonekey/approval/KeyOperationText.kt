package com.bartmr.phonekey.approval

class KeyOperationText(
    val verb: String,
    val displayVerb: String,
    val gerund: String,
    val approvalTitle: String,
    val notificationTitle: String,
) {
    companion object {
        fun of(operation: KeyOperation): KeyOperationText = when (operation) {
            KeyOperation.SIGN -> KeyOperationText(
                verb = "sign",
                displayVerb = "Sign",
                gerund = "signing",
                approvalTitle = "Approve signing",
                notificationTitle = "Signing requested",
            )
            KeyOperation.ENCRYPT -> KeyOperationText(
                verb = "encrypt",
                displayVerb = "Encrypt",
                gerund = "encrypting",
                approvalTitle = "Approve encryption",
                notificationTitle = "Encryption requested",
            )
            KeyOperation.DECRYPT -> KeyOperationText(
                verb = "decrypt",
                displayVerb = "Decrypt",
                gerund = "decrypting",
                approvalTitle = "Approve decryption",
                notificationTitle = "Decryption requested",
            )
        }
    }
}
