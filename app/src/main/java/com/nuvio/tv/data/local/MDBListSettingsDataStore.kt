package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.MDBListSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MDBListSettingsDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "mdblist_settings"
    }

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private val enabledKey = booleanPreferencesKey("mdblist_enabled")
    private val apiKeyKey = stringPreferencesKey("mdblist_api_key")
    private val showTraktKey = booleanPreferencesKey("mdblist_show_trakt")
    private val showImdbKey = booleanPreferencesKey("mdblist_show_imdb")
    private val showTmdbKey = booleanPreferencesKey("mdblist_show_tmdb")
    private val showLetterboxdKey = booleanPreferencesKey("mdblist_show_letterboxd")
    private val showTomatoesKey = booleanPreferencesKey("mdblist_show_tomatoes")
    private val showAudienceKey = booleanPreferencesKey("mdblist_show_audience")
    private val showMetacriticKey = booleanPreferencesKey("mdblist_show_metacritic")
    private val showMalKey = booleanPreferencesKey("mdblist_show_mal")
    private val showOnHeroKey = booleanPreferencesKey("mdblist_show_on_hero")
    private val ratingOrderKey = stringPreferencesKey("mdblist_rating_order")

    val settings: Flow<MDBListSettings> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { prefs ->
            val builtInKey = com.nuvio.tv.BuildConfig.MDBLIST_CLIENT_ID.trim()
            val effectiveKey = prefs[apiKeyKey]?.trim()?.takeIf { it.isNotEmpty() } ?: builtInKey
            val hasKey = effectiveKey.isNotEmpty()
            MDBListSettings(
                enabled = prefs[enabledKey] ?: hasKey,
                apiKey = effectiveKey,
                showTrakt = prefs[showTraktKey] ?: false,
                showImdb = prefs[showImdbKey] ?: true,
                showTmdb = prefs[showTmdbKey] ?: false,
                showLetterboxd = prefs[showLetterboxdKey] ?: false,
                showTomatoes = prefs[showTomatoesKey] ?: true,
                showAudience = prefs[showAudienceKey] ?: false,
                showMetacritic = prefs[showMetacriticKey] ?: true,
                showMal = prefs[showMalKey] ?: false,
                showOnHero = prefs[showOnHeroKey] ?: hasKey,
                ratingOrder = prefs[ratingOrderKey]?.split(",")?.filter { it.isNotBlank() }
                    ?: listOf("imdb", "tomatoes", "metacritic", "audience", "tmdb", "trakt", "letterboxd", "mal")
            )
        }
    }

    suspend fun setEnabled(enabled: Boolean) {
        store().edit { it[enabledKey] = enabled }
    }

    suspend fun setApiKey(apiKey: String) {
        store().edit { it[apiKeyKey] = apiKey.trim() }
    }

    suspend fun setShowTrakt(enabled: Boolean) {
        store().edit { it[showTraktKey] = enabled }
    }

    suspend fun setShowImdb(enabled: Boolean) {
        store().edit { it[showImdbKey] = enabled }
    }

    suspend fun setShowTmdb(enabled: Boolean) {
        store().edit { it[showTmdbKey] = enabled }
    }

    suspend fun setShowLetterboxd(enabled: Boolean) {
        store().edit { it[showLetterboxdKey] = enabled }
    }

    suspend fun setShowTomatoes(enabled: Boolean) {
        store().edit { it[showTomatoesKey] = enabled }
    }

    suspend fun setShowAudience(enabled: Boolean) {
        store().edit { it[showAudienceKey] = enabled }
    }

    suspend fun setShowMetacritic(enabled: Boolean) {
        store().edit { it[showMetacriticKey] = enabled }
    }

    suspend fun setShowMal(enabled: Boolean) {
        store().edit { it[showMalKey] = enabled }
    }

    suspend fun setShowOnHero(enabled: Boolean) {
        store().edit { it[showOnHeroKey] = enabled }
    }

    suspend fun setRatingOrder(order: List<String>) {
        store().edit { it[ratingOrderKey] = order.joinToString(",") }
    }
}
