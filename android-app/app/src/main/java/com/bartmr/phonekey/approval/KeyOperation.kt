package com.bartmr.phonekey.approval

enum class KeyOperation(
    val verb: String,
    val displayVerb: String,
    val gerund: String,
    val approvalTitle: String,
    val notificationTitle: String,
) {
    SIGN(
        verb = "sign",
        displayVerb = "Sign",
        gerund = "signing",
        approvalTitle = "Approve signing",
        notificationTitle = "Signing requested",
    ),
    ENCRYPT(
        verb = "encrypt",
        displayVerb = "Encrypt",
        gerund = "encrypting",
        approvalTitle = "Approve encryption",
        notificationTitle = "Encryption requested",
    ),
    DECRYPT(
        verb = "decrypt",
        displayVerb = "Decrypt",
        gerund = "decrypting",
        approvalTitle = "Approve decryption",
        notificationTitle = "Decryption requested",
    ),
}
