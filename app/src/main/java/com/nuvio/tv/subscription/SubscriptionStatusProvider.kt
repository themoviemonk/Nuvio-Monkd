package com.nuvio.tv.subscription

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Read-only ContentProvider exposing non-sensitive subscription display metadata
 * (client name, plan, expiry date, active state) to MovieMonk Launcher so the
 * launcher's glass welcome widget stays synced without requiring a second login.
 *
 * Access codes and server credentials are never exposed.
 */
class SubscriptionStatusProvider : ContentProvider() {

    companion object {
        const val PREFS_NAME = "themoviemonk_subscription"
        const val KEY_LAST_PLAN = "last_plan"
        const val KEY_LAST_EXPIRY_EPOCH_DAY = "last_expiry_epoch_day"
        const val KEY_LAST_NETWORK_EPOCH_DAY = "last_network_epoch_day"
        const val KEY_LAST_VERIFIED_ACTIVE = "last_verified_active"
        const val KEY_LAST_CLIENT_NAME = "last_client_name"

        const val COL_IS_ACTIVE = "is_active"
        const val COL_CLIENT_NAME = "client_name"
        const val COL_PLAN = "plan"
        const val COL_EXPIRY_EPOCH_DAY = "expiry_epoch_day"
        const val COL_FORMATTED_EXPIRY = "formatted_expiry"
        const val COL_DAYS_REMAINING = "days_remaining"
        const val COL_IS_EXPIRING_SOON = "is_expiring_soon"

        const val ACTION_SUBSCRIPTION_UPDATED = "id.themoviemonk.action.SUBSCRIPTION_UPDATED"

        val ALLOWED_LAUNCHER_PACKAGES = setOf(
            "id.themoviemonk.launcher",
            "id.themoviemonk.launcher.debug"
        )

        private val COLUMNS = arrayOf(
            COL_IS_ACTIVE,
            COL_CLIENT_NAME,
            COL_PLAN,
            COL_EXPIRY_EPOCH_DAY,
            COL_FORMATTED_EXPIRY,
            COL_DAYS_REMAINING,
            COL_IS_EXPIRING_SOON
        )
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        if (!isCallerAllowed(ctx)) return null

        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isActive = prefs.getBoolean(KEY_LAST_VERIFIED_ACTIVE, false)
        val clientName = prefs.getString(KEY_LAST_CLIENT_NAME, "").orEmpty().trim()
        val plan = prefs.getString(KEY_LAST_PLAN, "").orEmpty().trim()
        val expiryEpochDay = prefs.getLong(KEY_LAST_EXPIRY_EPOCH_DAY, -1L)
        val lastNetEpochDay = prefs.getLong(KEY_LAST_NETWORK_EPOCH_DAY, -1L)

        var formattedExpiry = ""
        var daysRemaining = -1L
        var isExpiringSoon = false

        if (expiryEpochDay >= 0L) {
            val expiryDate = LocalDate.ofEpochDay(expiryEpochDay)
            formattedExpiry = expiryDate.format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))
            val referenceDate = if (lastNetEpochDay >= 0L) {
                LocalDate.ofEpochDay(lastNetEpochDay)
            } else {
                LocalDate.now()
            }
            daysRemaining = ChronoUnit.DAYS.between(referenceDate, expiryDate)
            isExpiringSoon = daysRemaining in 0L..6L
        }

        val cursor = MatrixCursor(COLUMNS, 1)
        cursor.addRow(
            arrayOf<Any>(
                if (isActive && daysRemaining >= 0L) 1 else 0,
                clientName,
                plan,
                expiryEpochDay,
                formattedExpiry,
                daysRemaining,
                if (isExpiringSoon) 1 else 0
            )
        )
        return cursor
    }

    private fun isCallerAllowed(ctx: Context): Boolean {
        val callerPkg = callingPackage
        if (callerPkg == ctx.packageName) return true
        if (callerPkg != null && callerPkg in ALLOWED_LAUNCHER_PACKAGES) return true

        val callingUid = Binder.getCallingUid()
        val pm = ctx.packageManager
        val packages = pm.getPackagesForUid(callingUid) ?: return false
        for (pkg in packages) {
            if (pkg in ALLOWED_LAUNCHER_PACKAGES) return true
            if (pm.checkSignatures(ctx.packageName, pkg) == PackageManager.SIGNATURE_MATCH) {
                return true
            }
        }
        return false
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.themoviemonk.subscription"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
