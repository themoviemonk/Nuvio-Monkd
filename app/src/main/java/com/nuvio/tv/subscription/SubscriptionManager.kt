package com.nuvio.tv.subscription

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.nuvio.tv.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.URLEncoder
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class SubscriptionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val remoteProvisioningManager: dagger.Lazy<RemoteProvisioningManager>
) {
    companion object {
        private const val TAG = "SubscriptionManager"
        private const val PREFS_NAME = "themoviemonk_subscription"

        private const val KEY_ACCESS_CODE = "access_code"
        private const val KEY_LAST_PLAN = "last_plan"
        private const val KEY_LAST_EXPIRY_EPOCH_DAY = "last_expiry_epoch_day"
        private const val KEY_LAST_NETWORK_EPOCH_DAY = "last_network_epoch_day"
        private const val KEY_LAST_VERIFIED_ACTIVE = "last_verified_active"
        private const val KEY_LAST_VERIFIED_ELAPSED_MS = "last_verified_elapsed_ms"
        private const val KEY_LAST_VERIFIED_WALL_MS = "last_verified_wall_ms"
        private const val KEY_LAST_BOOT_COUNT = "last_boot_count"
        private const val KEY_FALLBACK_DEVICE_ID = "fallback_device_id"
        private const val KEY_LAST_CLIENT_NAME = "last_client_name"

        private const val OFFLINE_GRACE_MS = 24L * 60L * 60L * 1000L // 24 hours
        private const val PERIODIC_CHECK_INTERVAL_MS = 4L * 60L * 60L * 1000L // 4 hours
        private const val RECHECK_DEBOUNCE_MS = 15_000L // avoid duplicate cold-start onCreate + onResume checks

        const val SHEET_CSV_URL =
            "https://docs.google.com/spreadsheets/d/e/2PACX-1vQ7a-xOIXOFhA0pcofcVBkzpcFvMxgehWVGNtrtVRHeD6Fl0fnwXCdvN0n98T8_VIJ-uGcwya7ZTOl8/pub?gid=0&single=true&output=csv"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<SubscriptionState>(SubscriptionState.Checking)
    val state: StateFlow<SubscriptionState> = _state.asStateFlow()

    private var periodicJob: Job? = null
    private var started = false
    @Volatile
    private var lastCheckStartedAtMs: Long = 0L

    fun start() {
        if (started) {
            recheckIfSaved()
            return
        }
        started = true
        lastCheckStartedAtMs = SystemClock.elapsedRealtime()
        // Instant cached launch: if this device was recently verified active and is still
        // within its expiry & offline grace window, unlock Home immediately so catalogs load
        // during the intro splash while live sheet + device-slot verification runs in background.
        val savedCode = prefs.getString(KEY_ACCESS_CODE, null)?.trim()
        val cachedActive = if (!savedCode.isNullOrEmpty()) {
            (evaluateOfflineGrace(savedCode) as? SubscriptionState.Active)?.copy(isOfflineGrace = false)
        } else {
            null
        }
        if (cachedActive != null) {
            _state.value = cachedActive
        }
        scope.launch {
            verifySavedCode(showCheckingState = cachedActive == null)
            startPeriodicChecks()
        }
    }

    private fun startPeriodicChecks() {
        periodicJob?.cancel()
        periodicJob = scope.launch {
            while (isActive) {
                delay(PERIODIC_CHECK_INTERVAL_MS)
                val savedCode = prefs.getString(KEY_ACCESS_CODE, null)?.trim()
                if (!savedCode.isNullOrEmpty()) {
                    verifySavedCode(showCheckingState = false)
                }
            }
        }
    }

    fun recheckIfSaved() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastCheckStartedAtMs < RECHECK_DEBOUNCE_MS) return
        lastCheckStartedAtMs = now
        scope.launch {
            val savedCode = prefs.getString(KEY_ACCESS_CODE, null)?.trim()
            if (!savedCode.isNullOrEmpty()) {
                verifySavedCode(showCheckingState = _state.value !is SubscriptionState.Active)
            }
        }
    }

    fun recheckNow() {
        scope.launch {
            val savedCode = prefs.getString(KEY_ACCESS_CODE, null)?.trim()
            if (savedCode.isNullOrEmpty()) {
                _state.value = SubscriptionState.NeedsActivation()
                return@launch
            }
            val current = _state.value
            if (current is SubscriptionState.Locked) {
                _state.value = current.copy(isChecking = true)
            } else {
                _state.value = SubscriptionState.Checking
            }
            verifySavedCode(showCheckingState = false)
        }
    }

    fun openNewCodeEntry() {
        _state.value = SubscriptionState.NeedsActivation()
    }

    fun submitAccessCode(rawCode: String) {
        val trimmed = rawCode.trim()
        if (trimmed.isEmpty()) {
            _state.value = SubscriptionState.NeedsActivation(
                isSubmitting = false,
                errorMessage = "Please enter your Access Code."
            )
            return
        }

        scope.launch {
            _state.value = SubscriptionState.NeedsActivation(isSubmitting = true, errorMessage = null)
            val fetchResult = fetchCsvWithNetworkDate()
            if (fetchResult == null) {
                _state.value = SubscriptionState.NeedsActivation(
                    isSubmitting = false,
                    errorMessage = "Could not connect to server. Check your internet connection and try again."
                )
                return@launch
            }

            val (csvBody, networkDate, networkWallMs) = fetchResult
            val record = SubscriptionCsvParser.findRecordByCode(csvBody, trimmed)
            if (record == null) {
                _state.value = SubscriptionState.NeedsActivation(
                    isSubmitting = false,
                    errorMessage = "Access Code not found. Please check your code and try again."
                )
                return@launch
            }

            if (!record.status.equals("ACTIVE", ignoreCase = true)) {
                saveVerificationState(
                    code = record.code,
                    plan = record.plan,
                    expiryDate = record.expiryDate,
                    networkDate = networkDate,
                    networkWallMs = networkWallMs,
                    isActive = false
                )
                triggerProvisioningWipe()
                _state.value = SubscriptionState.Locked(
                    code = record.code,
                    reason = "Account status: ${record.status.ifEmpty { "INACTIVE" }}"
                )
                return@launch
            }

            val daysRemaining = ChronoUnit.DAYS.between(networkDate, record.expiryDate)
            if (daysRemaining < 0L) {
                saveVerificationState(
                    code = record.code,
                    plan = record.plan,
                    expiryDate = record.expiryDate,
                    networkDate = networkDate,
                    networkWallMs = networkWallMs,
                    isActive = false
                )
                triggerProvisioningWipe()
                _state.value = SubscriptionState.Locked(
                    code = record.code,
                    reason = "Expired on ${record.expiryDate}"
                )
                return@launch
            }

            val deviceCheck = checkDeviceSlot(record.code, record.maxConnections)
            if (deviceCheck is DeviceSlotResult.Denied) {
                triggerProvisioningWipe()
                _state.value = SubscriptionState.NeedsActivation(
                    isSubmitting = false,
                    errorMessage = deviceCheck.message
                )
                return@launch
            }

            val resolvedClientName = resolveClientName(deviceCheck)
            saveVerificationState(
                code = record.code,
                plan = record.plan,
                expiryDate = record.expiryDate,
                networkDate = networkDate,
                networkWallMs = networkWallMs,
                isActive = true,
                clientName = resolvedClientName
            )
            _state.value = SubscriptionState.Active(
                code = record.code,
                plan = record.plan,
                expiryDate = record.expiryDate,
                daysRemaining = daysRemaining,
                isOfflineGrace = false,
                clientName = resolvedClientName
            )
            if (deviceCheck is DeviceSlotResult.Allowed) {
                deviceCheck.provisioning?.let { triggerProvisioningApply(it) }
            }
        }
    }

    private suspend fun verifySavedCode(showCheckingState: Boolean) {
        val savedCode = prefs.getString(KEY_ACCESS_CODE, null)?.trim()
        if (savedCode.isNullOrEmpty()) {
            _state.value = SubscriptionState.NeedsActivation()
            return
        }

        if (showCheckingState) {
            _state.value = SubscriptionState.Checking
        }

        val fetchResult = fetchCsvWithNetworkDate()
        if (fetchResult == null) {
            val graceState = evaluateOfflineGrace(savedCode)
            _state.value = graceState
            return
        }

        val (csvBody, networkDate, networkWallMs) = fetchResult
        val record = SubscriptionCsvParser.findRecordByCode(csvBody, savedCode)
        if (record == null) {
            markLockedInPrefs()
            triggerProvisioningWipe()
            _state.value = SubscriptionState.Locked(
                code = savedCode,
                reason = "Access Code removed or disconnected."
            )
            return
        }

        val isActiveStatus = record.status.equals("ACTIVE", ignoreCase = true)
        val daysRemaining = ChronoUnit.DAYS.between(networkDate, record.expiryDate)

        if (!isActiveStatus || daysRemaining < 0L) {
            saveVerificationState(
                code = record.code,
                plan = record.plan,
                expiryDate = record.expiryDate,
                networkDate = networkDate,
                networkWallMs = networkWallMs,
                isActive = false
            )
            triggerProvisioningWipe()
            val reason = if (!isActiveStatus) {
                "Account status: ${record.status.ifEmpty { "DISCONNECTED" }}"
            } else {
                "Subscription expired on ${record.expiryDate}"
            }
            _state.value = SubscriptionState.Locked(
                code = record.code,
                reason = reason
            )
            return
        }

        val deviceCheck = checkDeviceSlot(record.code, record.maxConnections)
        if (deviceCheck is DeviceSlotResult.Denied) {
            markLockedInPrefs()
            triggerProvisioningWipe()
            _state.value = SubscriptionState.Locked(
                code = record.code,
                reason = deviceCheck.message
            )
            return
        }

        val resolvedClientName = resolveClientName(deviceCheck)
        saveVerificationState(
            code = record.code,
            plan = record.plan,
            expiryDate = record.expiryDate,
            networkDate = networkDate,
            networkWallMs = networkWallMs,
            isActive = true,
            clientName = resolvedClientName
        )
        _state.value = SubscriptionState.Active(
            code = record.code,
            plan = record.plan,
            expiryDate = record.expiryDate,
            daysRemaining = daysRemaining,
            isOfflineGrace = false,
            clientName = resolvedClientName
        )
        if (deviceCheck is DeviceSlotResult.Allowed) {
            deviceCheck.provisioning?.let { triggerProvisioningApply(it) }
        }
    }

    private fun evaluateOfflineGrace(savedCode: String): SubscriptionState {
        val wasActive = prefs.getBoolean(KEY_LAST_VERIFIED_ACTIVE, false)
        if (!wasActive) {
            return SubscriptionState.Locked(
                code = savedCode,
                reason = "Unable to verify subscription. Connect to the internet and try again."
            )
        }

        val savedPlan = prefs.getString(KEY_LAST_PLAN, "TheMovieMonk") ?: "TheMovieMonk"
        val expiryEpochDay = prefs.getLong(KEY_LAST_EXPIRY_EPOCH_DAY, -1L)
        val lastNetEpochDay = prefs.getLong(KEY_LAST_NETWORK_EPOCH_DAY, -1L)
        val lastElapsedMs = prefs.getLong(KEY_LAST_VERIFIED_ELAPSED_MS, -1L)
        val lastWallMs = prefs.getLong(KEY_LAST_VERIFIED_WALL_MS, -1L)
        val savedBootCount = prefs.getInt(KEY_LAST_BOOT_COUNT, -1)

        if (expiryEpochDay < 0L || lastNetEpochDay < 0L) {
            return SubscriptionState.Locked(
                code = savedCode,
                reason = "Unable to verify subscription offline."
            )
        }

        val currentBootCount = currentBootCount()
        val elapsedWithinGrace = if (savedBootCount >= 0 && currentBootCount == savedBootCount && lastElapsedMs >= 0L) {
            val delta = SystemClock.elapsedRealtime() - lastElapsedMs
            delta in 0L..OFFLINE_GRACE_MS
        } else if (lastWallMs > 0L) {
            val delta = System.currentTimeMillis() - lastWallMs
            delta in 0L..OFFLINE_GRACE_MS
        } else {
            false
        }

        if (!elapsedWithinGrace) {
            return SubscriptionState.Locked(
                code = savedCode,
                reason = "Offline grace period (24h) ended. Connect to the internet and check again."
            )
        }

        val expiryDate = LocalDate.ofEpochDay(expiryEpochDay)
        val lastNetworkDate = LocalDate.ofEpochDay(lastNetEpochDay)
        val daysRemaining = ChronoUnit.DAYS.between(lastNetworkDate, expiryDate)
        if (daysRemaining < 0L) {
            return SubscriptionState.Locked(
                code = savedCode,
                reason = "Subscription expired on $expiryDate"
            )
        }

        return SubscriptionState.Active(
            code = savedCode,
            plan = savedPlan,
            expiryDate = expiryDate,
            daysRemaining = daysRemaining,
            isOfflineGrace = true,
            clientName = prefs.getString(KEY_LAST_CLIENT_NAME, "").orEmpty().trim()
        )
    }

    private fun resolveClientName(deviceCheck: DeviceSlotResult): String {
        val prov = (deviceCheck as? DeviceSlotResult.Allowed)?.provisioning
        return if (prov != null) {
            prov.clientName.trim()
        } else {
            prefs.getString(KEY_LAST_CLIENT_NAME, "").orEmpty().trim()
        }
    }

    private fun saveVerificationState(
        code: String,
        plan: String,
        expiryDate: LocalDate,
        networkDate: LocalDate,
        networkWallMs: Long,
        isActive: Boolean,
        clientName: String? = null
    ) {
        val editor = prefs.edit()
            .putString(KEY_ACCESS_CODE, code)
            .putString(KEY_LAST_PLAN, plan)
            .putLong(KEY_LAST_EXPIRY_EPOCH_DAY, expiryDate.toEpochDay())
            .putLong(KEY_LAST_NETWORK_EPOCH_DAY, networkDate.toEpochDay())
            .putBoolean(KEY_LAST_VERIFIED_ACTIVE, isActive)
            .putLong(KEY_LAST_VERIFIED_ELAPSED_MS, SystemClock.elapsedRealtime())
            .putLong(KEY_LAST_VERIFIED_WALL_MS, networkWallMs)
            .putInt(KEY_LAST_BOOT_COUNT, currentBootCount())
        if (clientName != null) {
            editor.putString(KEY_LAST_CLIENT_NAME, clientName)
        }
        editor.apply()
        notifyLauncherSubscriptionUpdated()
    }

    private fun markLockedInPrefs() {
        prefs.edit()
            .putBoolean(KEY_LAST_VERIFIED_ACTIVE, false)
            .apply()
        notifyLauncherSubscriptionUpdated()
    }

    private fun notifyLauncherSubscriptionUpdated() {
        for (pkg in SubscriptionStatusProvider.ALLOWED_LAUNCHER_PACKAGES) {
            runCatching {
                context.sendBroadcast(
                    Intent(SubscriptionStatusProvider.ACTION_SUBSCRIPTION_UPDATED).setPackage(pkg)
                )
            }
        }
    }

    private fun currentBootCount(): Int {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        } catch (_: Exception) {
            -1
        }
    }

    private fun stableDeviceId(): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()?.trim().orEmpty()
        if (androidId.isNotEmpty() && androidId != "9774d56d682e549c") {
            return androidId
        }
        val existing = prefs.getString(KEY_FALLBACK_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_FALLBACK_DEVICE_ID, generated).apply()
        return generated
    }

    private fun deviceDisplayName(): String {
        return "${Build.MANUFACTURER.orEmpty().trim()} ${Build.MODEL.orEmpty().trim()}".trim().ifEmpty { "Android TV" }
    }

    private sealed class DeviceSlotResult {
        data class Allowed(val provisioning: RemoteProvisioningConfig? = null) : DeviceSlotResult()
        data class Denied(val message: String) : DeviceSlotResult()
    }

    private fun triggerProvisioningApply(config: RemoteProvisioningConfig) {
        scope.launch {
            runCatching { remoteProvisioningManager.get().applyProvisioning(config) }
                .onFailure { Log.w(TAG, "Provisioning apply failed: ${it.message}") }
        }
    }

    private fun triggerProvisioningWipe() {
        scope.launch {
            runCatching { remoteProvisioningManager.get().wipeAllManaged() }
                .onFailure { Log.w(TAG, "Provisioning wipe failed: ${it.message}") }
        }
    }

    private fun parseProvisioning(json: JSONObject): RemoteProvisioningConfig? {
        val provObj = json.optJSONObject("provisioning") ?: return null
        val found = provObj.optBoolean("found", false)
        val status = provObj.optString("status", "")
        val addons = mutableListOf<String>()
        val addonsArr = provObj.optJSONArray("addons")
        if (addonsArr != null) {
            for (i in 0 until addonsArr.length()) {
                val u = addonsArr.optString(i).trim()
                if (u.isNotEmpty()) addons.add(u)
            }
        } else {
            val rawAddons = provObj.optString("addons", "")
            // Never split on ',' or '|' — Torrentio / AIOStreams URLs contain them in the config path.
            rawAddons.split(Regex("[\\r\\n;\\s]+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { addons.add(it) }
        }
        return RemoteProvisioningConfig(
            found = found,
            status = status,
            addons = addons,
            iptvUrl = provObj.optString("iptvUrl", "").trim(),
            iptvUsername = provObj.optString("iptvUsername", "").trim(),
            iptvPassword = provObj.optString("iptvPassword", "").trim(),
            clientName = provObj.optString("clientName", "").trim()
        )
    }

    private suspend fun checkDeviceSlot(code: String, maxConnections: Int): DeviceSlotResult = withContext(Dispatchers.IO) {
        val registryBase = BuildConfig.DEVICE_REGISTRY_URL.trim()
        if (registryBase.isEmpty()) return@withContext DeviceSlotResult.Allowed()

        val sep = if (registryBase.contains('?')) '&' else '?'
        val url = buildString {
            append(registryBase)
            append(sep)
            append("code=").append(URLEncoder.encode(code, "UTF-8"))
            append("&deviceId=").append(URLEncoder.encode(stableDeviceId(), "UTF-8"))
            append("&deviceName=").append(URLEncoder.encode(deviceDisplayName(), "UTF-8"))
            append("&max=").append(maxConnections.coerceAtLeast(1))
        }

        // Retry once on transient failure (Google Apps Script cold starts occasionally time out).
        repeat(2) { attempt ->
            try {
                val request = Request.Builder()
                    .url(url)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Device registry returned HTTP ${response.code} (attempt ${attempt + 1})")
                        if (attempt == 0) {
                            delay(1_500L)
                            return@repeat
                        }
                        return@withContext DeviceSlotResult.Allowed()
                    }
                    val text = response.body?.string().orEmpty()
                    val json = JSONObject(text)
                    val allowed = json.optBoolean("allowed", true)
                    return@withContext if (!allowed) {
                        val used = json.optInt("used", maxConnections)
                        val max = json.optInt("max", maxConnections)
                        val msg = json.optString("message").takeIf { it.isNotBlank() }
                            ?: "Device limit reached ($used/$max devices). Contact TheMovieMonk @ID on WhatsApp (+6281311556610)."
                        DeviceSlotResult.Denied(msg)
                    } else {
                        DeviceSlotResult.Allowed(provisioning = parseProvisioning(json))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Device registry check error (attempt ${attempt + 1}): ${e.message}")
                if (attempt == 0) {
                    delay(1_500L)
                }
            }
        }
        DeviceSlotResult.Allowed()
    }

    private data class CsvFetchResult(
        val body: String,
        val networkDate: LocalDate,
        val networkWallMs: Long
    )

    private suspend fun fetchCsvWithNetworkDate(): CsvFetchResult? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(SHEET_CSV_URL)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache, no-store, must-revalidate")
                .header("Pragma", "no-cache")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "CSV fetch failed with HTTP ${response.code}")
                    return@withContext null
                }
                val dateHeader = response.header("Date")
                val parsedDate = SubscriptionCsvParser.parseHttpDateToUtcLocalDate(dateHeader)
                if (parsedDate == null) {
                    Log.w(TAG, "Missing or unparseable HTTP Date header: $dateHeader")
                    return@withContext null
                }
                val body = response.body?.string() ?: return@withContext null
                CsvFetchResult(
                    body = body,
                    networkDate = parsedDate.first,
                    networkWallMs = parsedDate.second
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "CSV fetch error: ${e.message}")
            null
        }
    }
}
