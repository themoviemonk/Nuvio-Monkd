package com.nuvio.tv.subscription

import android.content.Context
import android.util.Log
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.PlaylistSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Applies remote managed Add-ons (e.g. Torrentio) and Xtream Codes IPTV credentials
 * returned by the private Google Apps Script provisioning endpoint, and wipes only
 * TheMovieMonk-managed items when disabled, cleared, or expired.
 */
@Singleton
class RemoteProvisioningManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val addonRepository: AddonRepository,
    private val addonPreferences: AddonPreferences,
    private val liveTvRepository: LiveTvRepository,
    private val liveTvPreferences: LiveTvPreferences
) {
    companion object {
        private const val TAG = "RemoteProvisioning"
        private const val PREFS_NAME = "themoviemonk_provisioning"
        private const val KEY_MANAGED_ADDONS = "managed_addon_urls"
        private const val KEY_MANAGED_IPTV_ID = "managed_iptv_id"
        private const val KEY_MANAGED_IPTV_SIG = "managed_iptv_sig"
        private const val MANAGED_IPTV_NAME = "TheMovieMonk IPTV"
        private const val MANIFEST_SUFFIX = "/manifest.json"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mutex = Mutex()

    suspend fun applyProvisioning(config: RemoteProvisioningConfig) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!config.found || !config.isProvisioningActive) {
                Log.i(TAG, "Provisioning inactive or removed (found=${config.found}, status=${config.status}); wiping managed services")
                wipeManagedInternal()
                return@withContext
            }

            syncManagedAddons(config.addons)
            syncManagedIptv(
                serverUrl = config.iptvUrl,
                username = config.iptvUsername,
                password = config.iptvPassword
            )
        }
    }

    suspend fun wipeAllManaged() = mutex.withLock {
        withContext(Dispatchers.IO) {
            wipeManagedInternal()
        }
    }

    /**
     * Returns the canonical URLs of currently active Sheet-managed addons (empty when
     * provisioning is inactive or wiped). Cloud account sync merges these so signing
     * into a Nuvio account never wipes out Sheet-provisioned Torrentio/addons.
     */
    fun getActiveManagedAddonUrls(): List<String> {
        return prefs.getStringSet(KEY_MANAGED_ADDONS, emptySet())
            ?.map { canonicalizeAddonUrl(it) }
            ?.filter {
                it.startsWith("http://", ignoreCase = true) ||
                    it.startsWith("https://", ignoreCase = true)
            }
            ?.distinctBy { it.lowercase() }
            .orEmpty()
    }

    private suspend fun wipeManagedInternal() {
        runCatching { removeManagedAddons(keepCanonicalKeys = emptySet()) }
            .onFailure { Log.w(TAG, "Failed wiping managed addons: ${it.message}") }
        runCatching { removeManagedIptv() }
            .onFailure { Log.w(TAG, "Failed wiping managed IPTV: ${it.message}") }
    }

    private suspend fun syncManagedAddons(rawUrls: List<String>) {
        runCatching {
            val desiredByKey = linkedMapOf<String, String>()
            rawUrls.forEach { raw ->
                val canonical = canonicalizeAddonUrl(raw)
                if (canonical.startsWith("http://", ignoreCase = true) ||
                    canonical.startsWith("https://", ignoreCase = true)
                ) {
                    desiredByKey.putIfAbsent(canonical.lowercase(), canonical)
                }
            }

            // 1. Remove any previously managed addons that are no longer assigned.
            removeManagedAddons(keepCanonicalKeys = desiredByKey.keys)

            // 2. Install any newly assigned addons that are not currently installed.
            val currentlyInstalledKeys = addonPreferences.installedAddonUrls.first()
                .map { canonicalizeAddonUrl(it).lowercase() }
                .toSet()

            desiredByKey.forEach { (key, canonicalUrl) ->
                if (key !in currentlyInstalledKeys) {
                    Log.i(TAG, "Installing managed addon: $canonicalUrl")
                    addonRepository.addAddon(canonicalUrl)
                    runCatching { addonRepository.fetchAddon(canonicalUrl) }
                        .onFailure { Log.w(TAG, "Manifest prefetch failed for $canonicalUrl: ${it.message}") }
                }
            }

            // 3. Persist the current set of managed addon URLs.
            prefs.edit()
                .putStringSet(KEY_MANAGED_ADDONS, desiredByKey.values.toSet())
                .commit()
        }.onFailure {
            Log.w(TAG, "Managed addon sync error: ${it.message}")
        }
    }

    private suspend fun removeManagedAddons(keepCanonicalKeys: Set<String>) {
        val previouslyManaged = prefs.getStringSet(KEY_MANAGED_ADDONS, emptySet())
            ?.toSet()
            .orEmpty()
        if (previouslyManaged.isEmpty()) return

        val remaining = mutableSetOf<String>()
        for (url in previouslyManaged) {
            val key = canonicalizeAddonUrl(url).lowercase()
            if (key in keepCanonicalKeys) {
                remaining.add(url)
            } else {
                Log.i(TAG, "Removing managed addon: $url")
                runCatching { addonRepository.removeAddon(url) }
                    .onFailure { Log.w(TAG, "Failed removing managed addon $url: ${it.message}") }
            }
        }
        prefs.edit()
            .putStringSet(KEY_MANAGED_ADDONS, remaining)
            .apply()
    }

    private suspend fun syncManagedIptv(
        serverUrl: String,
        username: String,
        password: String
    ) {
        runCatching {
            val cleanServer = PlaylistSource.cleanXtreamServer(serverUrl)
            val fromLink = PlaylistSource.credentialsFromLink(serverUrl)
            val cleanUser = username.trim().ifBlank { fromLink?.first.orEmpty().trim() }
            val cleanPass = password.trim().ifBlank { fromLink?.second.orEmpty().trim() }

            val hasValidCreds = cleanServer.isNotBlank() &&
                (cleanServer.startsWith("http://", ignoreCase = true) ||
                    cleanServer.startsWith("https://", ignoreCase = true)) &&
                cleanUser.isNotBlank() &&
                cleanPass.isNotBlank()

            if (!hasValidCreds) {
                removeManagedIptv()
                return
            }

            val desiredSig = "$cleanServer|$cleanUser|$cleanPass"
            val savedId = prefs.getString(KEY_MANAGED_IPTV_ID, null)?.takeIf { it.isNotBlank() }
            val savedSig = prefs.getString(KEY_MANAGED_IPTV_SIG, null)
            val currentPlaylists = liveTvPreferences.currentPlaylists()
            val existing = savedId?.let { id -> currentPlaylists.firstOrNull { it.id == id } }

            if (existing != null) {
                val credsMatch = existing.isXtream &&
                    existing.xtreamServer == cleanServer &&
                    existing.xtreamUsername == cleanUser &&
                    existing.xtreamPassword == cleanPass &&
                    existing.enabled
                if (credsMatch && savedSig == desiredSig) {
                    liveTvRepository.ensureLoaded(updateCheckDelayMs = 0L)
                    return
                }
                Log.i(TAG, "Updating managed Xtream IPTV playlist id=${existing.id}")
                liveTvRepository.updatePlaylist(
                    existing.copy(
                        name = existing.name.ifBlank { MANAGED_IPTV_NAME },
                        url = "",
                        enabled = true,
                        xtreamServer = cleanServer,
                        xtreamUsername = cleanUser,
                        xtreamPassword = cleanPass,
                        importLive = true,
                        importVod = true
                    )
                )
                liveTvRepository.ensureLoaded(updateCheckDelayMs = 0L)
                prefs.edit()
                    .putString(KEY_MANAGED_IPTV_ID, existing.id)
                    .putString(KEY_MANAGED_IPTV_SIG, desiredSig)
                    .commit()
            } else {
                // Check if an identical Xtream playlist already exists (e.g., user added it manually before)
                val matchingManual = currentPlaylists.firstOrNull {
                    it.isXtream &&
                        it.xtreamServer.equals(cleanServer, ignoreCase = true) &&
                        it.xtreamUsername == cleanUser &&
                        it.xtreamPassword == cleanPass
                }
                val managedId = if (matchingManual != null) {
                    if (!matchingManual.enabled) {
                        liveTvRepository.setPlaylistEnabled(matchingManual.id, true)
                    }
                    matchingManual.id
                } else {
                    Log.i(TAG, "Adding managed Xtream IPTV playlist for server=$cleanServer")
                    liveTvRepository.addXtream(
                        name = MANAGED_IPTV_NAME,
                        server = cleanServer,
                        username = cleanUser,
                        password = cleanPass,
                        importVod = true,
                        importLive = true
                    )
                }
                liveTvRepository.ensureLoaded(updateCheckDelayMs = 0L)
                prefs.edit()
                    .putString(KEY_MANAGED_IPTV_ID, managedId)
                    .putString(KEY_MANAGED_IPTV_SIG, desiredSig)
                    .commit()
            }
        }.onFailure {
            Log.w(TAG, "Managed IPTV sync error: ${it.message}")
        }
    }

    private suspend fun removeManagedIptv() {
        val savedId = prefs.getString(KEY_MANAGED_IPTV_ID, null)?.takeIf { it.isNotBlank() }
        if (savedId != null) {
            val exists = liveTvPreferences.currentPlaylists().any { it.id == savedId }
            if (exists) {
                Log.i(TAG, "Removing managed Xtream IPTV playlist id=$savedId")
                liveTvRepository.removePlaylist(savedId)
            }
        }
        prefs.edit()
            .remove(KEY_MANAGED_IPTV_ID)
            .remove(KEY_MANAGED_IPTV_SIG)
            .apply()
    }

    private fun canonicalizeAddonUrl(url: String): String {
        val cleaned = url
            .replace(Regex("[\\u200B-\\u200D\\u2060\\uFEFF\\u00A0]"), "")
            .trim()
        val withHttpScheme = if (cleaned.startsWith("stremio://", ignoreCase = true)) {
            "https://" + cleaned.substring("stremio://".length)
        } else {
            cleaned
        }
        val trimmed = withHttpScheme.trimEnd('/')
        val queryStart = trimmed.indexOf('?')
        val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
        val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
        val cleanPath = if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) {
            path.dropLast(MANIFEST_SUFFIX.length).trimEnd('/')
        } else {
            path.trimEnd('/')
        }
        return cleanPath + query
    }
}
