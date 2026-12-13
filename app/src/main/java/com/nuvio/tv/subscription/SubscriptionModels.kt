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
        val isOfflineGrace: Boolean = false,
        val clientName: String = ""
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

data class RemoteProvisioningConfig(
    val found: Boolean,
    val status: String,
    val addons: List<String>,
    val iptvUrl: String,
    val iptvUsername: String,
    val iptvPassword: String,
    val clientName: String = ""
) {
    val isProvisioningActive: Boolean
        get() {
            val normalized = status.trim()
            return normalized.isEmpty() ||
                normalized.equals("ACTIVE", ignoreCase = true) ||
                normalized.equals("ON", ignoreCase = true) ||
                normalized.equals("ENABLED", ignoreCase = true) ||
                normalized.equals("YES", ignoreCase = true) ||
                normalized.equals("TRUE", ignoreCase = true) ||
                normalized == "1" ||
                normalized.equals("OK", ignoreCase = true) ||
                normalized.equals("LIVE", ignoreCase = true)
        }
}

val LocalSubscriptionState = compositionLocalOf<SubscriptionState> { SubscriptionState.Checking }
