package com.bartmr.phonekey.approval

/**
 * Result of trying to create a [ApprovalRequest]. Only one request can be pending at a time, so
 * creation fails with [Busy] when another request has not finished yet.
 */
sealed interface ApprovalRequestCreationResult<out T : ApprovalRequest> {
    data class Created<T : ApprovalRequest>(val request: T) : ApprovalRequestCreationResult<T>
    data object Busy : ApprovalRequestCreationResult<Nothing>
}
