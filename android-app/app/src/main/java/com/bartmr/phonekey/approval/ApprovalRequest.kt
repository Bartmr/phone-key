package com.bartmr.phonekey.approval

/** How long a request waits for the user to respond before it is denied. */
internal const val APPROVAL_TIMEOUT_MS = 60_000L

/**
 * Union type for the single request that can be pending at any time: either a
 * [UserPresenceApprovalRequest] or a [UserAuthenticationApprovalRequest].
 */
sealed interface ApprovalRequest {
    val id: String
    val operation: KeyOperation
}
