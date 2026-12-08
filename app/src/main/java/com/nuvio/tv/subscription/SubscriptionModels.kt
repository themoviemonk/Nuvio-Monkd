package com.nuvio.tv.subscription

import androidx.compose.runtime.compositionLocalOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SubscriptionRecord(
    val code: String,
    val startDateRaw: String,
    val plan: String,
    val maxConnections: Int = 1,
    val durationRaw: String,
    val expiryDate: LocalDate,
    val status: String
)

sealed class SubscriptionState {
    data object Checking : SubscriptionState()

    data class NeedsActivation(
        val isSubmitting: Boolean = false,
        val errorMessage: String? = null
    ) : SubscriptionState()

    data class Active(
        val code: String,
        val plan: String,
        val expiryDate: LocalDate,
        val daysRemaining: Long,
        val isOfflineGrace: Boolean = false
    ) : SubscriptionState() {
        val formattedExpiry: String
            get() = expiryDate.format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))

        val isExpiringSoon: Boolean
            get() = daysRemaining < 7L
    }

    data class Locked(
        val code: String,
        val reason: String,
        val isChecking: Boolean = false
    ) : SubscriptionState()
}

val LocalSubscriptionState = compositionLocalOf<SubscriptionState> { SubscriptionState.Checking }
