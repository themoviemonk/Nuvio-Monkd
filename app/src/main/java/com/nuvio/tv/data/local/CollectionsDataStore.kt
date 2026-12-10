package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionCatalogSource
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.CollectionSource
import com.nuvio.tv.domain.model.FolderViewMode
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.TmdbCollectionFilters
import com.nuvio.tv.domain.model.TmdbCollectionMediaType
import com.nuvio.tv.domain.model.TmdbCollectionSort
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import com.nuvio.tv.domain.model.TraktCollectionSource
import com.nuvio.tv.domain.model.TraktListSort
import com.nuvio.tv.domain.model.TraktSortHow
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ValidationResult(
    val valid: Boolean,
    val error: String? = null,
    val collectionCount: Int = 0,
    val folderCount: Int = 0
)

@Singleton
class CollectionsDataStore @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "collections"
    }

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private val gson = Gson()
    private val collectionsKey = stringPreferencesKey("collections_json")
    private val defaultStreamingSeededKey = booleanPreferencesKey("default_streaming_seeded")
    private fun string(resId: Int, vararg args: Any): String = appContext.getString(resId, *args)

    private fun resolveCollections(prefs: androidx.datastore.preferences.core.Preferences): List<Collection> {
        val raw = prefs[collectionsKey]
        val parsed = parseCollections(raw)
        if (parsed.isNotEmpty() || prefs[defaultStreamingSeededKey] == true) {
            val localGifMap = mapOf(
                "stream_jiohotstar" to "file:///android_asset/streaming_gifs/jiohotstar.gif",
                "stream_zee5" to "file:///android_asset/streaming_gifs/zee5.gif",
                "stream_sonyliv" to "file:///android_asset/streaming_gifs/sonyliv.gif"
            )
            return parsed.map { collection ->
                when (collection.id) {
                    "default_streaming_services" -> collection.copy(
                        viewMode = if (collection.viewMode == FolderViewMode.TABBED_GRID) {
                            FolderViewMode.FOLLOW_LAYOUT
                        } else {
                            collection.viewMode
                        },
                        folders = collection.folders.map { folder ->
                            val gif = localGifMap[folder.id]
                            if (gif != null && folder.focusGifUrl.isNullOrBlank()) {
                                folder.copy(focusGifUrl = gif, focusGifEnabled = true)
                            } else {
                                folder
                            }
                        }
                    )
                    "default_genres" -> collection.copy(
                        viewMode = if (collection.viewMode == FolderViewMode.TABBED_GRID) {
                            FolderViewMode.FOLLOW_LAYOUT
                        } else {
                            collection.viewMode
                        }
                    )
                    else -> collection
                }
            }
        }
        return defaultStreamingCollections()
    }

    private fun defaultStreamingCollections(): List<Collection> {
        val nonEnglishLangs = "es|ko|ja|fr|de|hi|it|pt|zh|tr|th|id|ta|te|ml|bn|sv|da|no|pl"
        val xperienceCdn = "https://cdn.xperience-app.com/covers"

        fun tmdbServiceSources(
            name: String,
            providerId: String,
            watchRegion: String
        ): List<CollectionSource> = listOf(
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Latest Releases",
                mediaType = TmdbCollectionMediaType.MOVIE,
                sortBy = TmdbCollectionSort.RELEASE_DATE_DESC.value,
                filters = TmdbCollectionFilters(
                    watchRegion = watchRegion,
                    withWatchProviders = providerId,
                    voteCountGte = 5
                )
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Latest Releases",
                mediaType = TmdbCollectionMediaType.TV,
                sortBy = TmdbCollectionSort.FIRST_AIR_DATE_DESC.value,
                filters = TmdbCollectionFilters(
                    watchRegion = watchRegion,
                    withWatchProviders = providerId,
                    voteCountGte = 5
                )
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Top 100 $name Shows (English)",
                mediaType = TmdbCollectionMediaType.TV,
                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                filters = TmdbCollectionFilters(
                    watchRegion = watchRegion,
                    withWatchProviders = providerId,
                    withOriginalLanguage = "en"
                )
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Top 100 $name Movies (English)",
                mediaType = TmdbCollectionMediaType.MOVIE,
                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                filters = TmdbCollectionFilters(
                    watchRegion = watchRegion,
                    withWatchProviders = providerId,
                    withOriginalLanguage = "en"
                )
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Top 100 $name Shows (Non-English)",
                mediaType = TmdbCollectionMediaType.TV,
                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                filters = TmdbCollectionFilters(
                    watchRegion = watchRegion,
                    withWatchProviders = providerId,
                    withOriginalLanguage = nonEnglishLangs
                )
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Top 100 $name Movies (Non-English)",
                mediaType = TmdbCollectionMediaType.MOVIE,
                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                filters = TmdbCollectionFilters(
                    watchRegion = watchRegion,
                    withWatchProviders = providerId,
                    withOriginalLanguage = nonEnglishLangs
                )
            )
        )

        fun xperienceServiceFolder(
            id: String,
            name: String,
            providerId: String,
            xperienceSlug: String,
            watchRegion: String = "US"
        ): CollectionFolder = CollectionFolder(
            id = id,
            title = name,
            coverImageUrl = "$xperienceCdn/default/streaming_services.$xperienceSlug.webp?v=9",
            focusGifUrl = "$xperienceCdn/default/streaming_services.$xperienceSlug.focus.gif?v=7",
            focusGifEnabled = true,
            titleLogoUrl = "$xperienceCdn/logomark/streaming_services.$xperienceSlug.logo.webp?v=10",
            heroBackdropUrl = "$xperienceCdn/default/streaming_services.$xperienceSlug.backdrop.webp?v=9",
            tileShape = PosterShape.LANDSCAPE,
            hideTitle = true,
            sources = tmdbServiceSources(name, providerId, watchRegion)
        )

        fun localServiceFolder(
            id: String,
            name: String,
            providerId: String,
            assetFile: String,
            watchRegion: String = "IN"
        ): CollectionFolder {
            val gifFile = assetFile.substringBeforeLast(".") + ".gif"
            return CollectionFolder(
                id = id,
                title = name,
                coverImageUrl = "file:///android_asset/streaming_tiles/$assetFile",
                focusGifUrl = "file:///android_asset/streaming_gifs/$gifFile",
                focusGifEnabled = true,
                titleLogoUrl = "file:///android_asset/streaming_logos/$assetFile",
                heroBackdropUrl = "file:///android_asset/streaming_glows/$assetFile",
                tileShape = PosterShape.LANDSCAPE,
                hideTitle = true,
                sources = tmdbServiceSources(name, providerId, watchRegion)
            )
        }

        fun genreFolder(
            id: String,
            name: String,
            slug: String,
            sources: List<CollectionSource>,
            coverVersion: Int = 7
        ): CollectionFolder = CollectionFolder(
            id = id,
            title = name,
            coverImageUrl = "$xperienceCdn/default/genres.$slug.webp?v=$coverVersion",
            focusGifUrl = null,
            focusGifEnabled = false,
            titleLogoUrl = "$xperienceCdn/default/genres.$slug.logo.webp?v=7",
            heroBackdropUrl = "$xperienceCdn/default/genres.$slug.backdrop.webp?v=7",
            tileShape = PosterShape.LANDSCAPE,
            hideTitle = true,
            sources = sources
        )

        fun genreMovieAndTvSources(
            name: String,
            movieFilters: TmdbCollectionFilters,
            tvFilters: TmdbCollectionFilters
        ): List<CollectionSource> = listOf(
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Popular $name Movies",
                mediaType = TmdbCollectionMediaType.MOVIE,
                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                filters = movieFilters
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Popular $name Shows",
                mediaType = TmdbCollectionMediaType.TV,
                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                filters = tvFilters
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Top Rated $name Movies",
                mediaType = TmdbCollectionMediaType.MOVIE,
                sortBy = TmdbCollectionSort.VOTE_AVERAGE_DESC.value,
                filters = movieFilters.copy(voteCountGte = movieFilters.voteCountGte ?: 200)
            ),
            TmdbCollectionSource(
                sourceType = TmdbCollectionSourceType.DISCOVER,
                title = "Top Rated $name Shows",
                mediaType = TmdbCollectionMediaType.TV,
                sortBy = TmdbCollectionSort.VOTE_AVERAGE_DESC.value,
                filters = tvFilters.copy(voteCountGte = tvFilters.voteCountGte ?: 100)
            )
        )

        return listOf(
            Collection(
                id = "default_streaming_services",
                title = "Streaming",
                pinToTop = true,
                focusGlowEnabled = true,
                viewMode = FolderViewMode.FOLLOW_LAYOUT,
                showAllTab = true,
                folders = listOf(
                    xperienceServiceFolder("stream_netflix", "Netflix", "8", "netflix"),
                    xperienceServiceFolder("stream_prime", "Prime Video", "9", "prime_video"),
                    xperienceServiceFolder("stream_disney", "Disney+", "337", "disney_plus"),
                    xperienceServiceFolder("stream_hbomax", "HBO Max", "1899", "hbo_max"),
                    xperienceServiceFolder("stream_appletv", "Apple TV+", "350", "apple_tv_plus"),
                    xperienceServiceFolder("stream_hulu", "Hulu", "15", "hulu"),
                    xperienceServiceFolder("stream_paramount", "Paramount+", "531", "paramount_plus"),
                    xperienceServiceFolder("stream_peacock", "Peacock", "386|387", "peacock"),
                    xperienceServiceFolder("stream_crunchyroll", "Crunchyroll", "283", "crunchyroll"),
                    xperienceServiceFolder("stream_shudder", "Shudder", "99", "shudder"),
                    xperienceServiceFolder("stream_mgmplus", "MGM+", "34|583|636", "mgm_plus"),
                    xperienceServiceFolder("stream_discoveryplus", "Discovery+", "520|403|584", "discovery_plus"),
                    localServiceFolder("stream_jiohotstar", "JioHotstar", "2336|122|220", "jiohotstar.png"),
                    localServiceFolder("stream_zee5", "ZEE5", "232", "zee5.png"),
                    localServiceFolder("stream_sonyliv", "SonyLIV", "237", "sonyliv.png")
                )
            ),
            Collection(
                id = "default_genres",
                title = "Genres",
                pinToTop = true,
                focusGlowEnabled = true,
                viewMode = FolderViewMode.FOLLOW_LAYOUT,
                showAllTab = true,
                folders = listOf(
                    genreFolder(
                        "genre_action", "Action", "action",
                        genreMovieAndTvSources("Action", TmdbCollectionFilters(withGenres = "28"), TmdbCollectionFilters(withGenres = "10759"))
                    ),
                    genreFolder(
                        "genre_comedy", "Comedy", "comedy",
                        genreMovieAndTvSources("Comedy", TmdbCollectionFilters(withGenres = "35"), TmdbCollectionFilters(withGenres = "35"))
                    ),
                    genreFolder(
                        "genre_drama", "Drama", "drama",
                        genreMovieAndTvSources("Drama", TmdbCollectionFilters(withGenres = "18"), TmdbCollectionFilters(withGenres = "18"))
                    ),
                    genreFolder(
                        "genre_scifi", "Sci-Fi", "sci_fi",
                        genreMovieAndTvSources("Sci-Fi", TmdbCollectionFilters(withGenres = "878"), TmdbCollectionFilters(withGenres = "10765"))
                    ),
                    genreFolder(
                        "genre_horror", "Horror", "horror",
                        genreMovieAndTvSources("Horror", TmdbCollectionFilters(withGenres = "27"), TmdbCollectionFilters(withGenres = "9648"))
                    ),
                    genreFolder(
                        "genre_crime", "Crime", "crime",
                        genreMovieAndTvSources("Crime", TmdbCollectionFilters(withGenres = "80"), TmdbCollectionFilters(withGenres = "80"))
                    ),
                    genreFolder(
                        "genre_fantasy", "Fantasy", "fantasy",
                        genreMovieAndTvSources("Fantasy", TmdbCollectionFilters(withGenres = "14"), TmdbCollectionFilters(withGenres = "10765"))
                    ),
                    genreFolder(
                        "genre_mystery", "Mystery", "mystery",
                        genreMovieAndTvSources("Mystery", TmdbCollectionFilters(withGenres = "9648"), TmdbCollectionFilters(withGenres = "9648"))
                    ),
                    genreFolder(
                        "genre_romance", "Romance", "romance",
                        genreMovieAndTvSources("Romance", TmdbCollectionFilters(withGenres = "10749"), TmdbCollectionFilters(withGenres = "18", withKeywords = "9840"))
                    ),
                    genreFolder(
                        "genre_thrillers", "Thrillers", "thrillers",
                        genreMovieAndTvSources("Thrillers", TmdbCollectionFilters(withGenres = "53"), TmdbCollectionFilters(withGenres = "80,9648"))
                    ),
                    genreFolder(
                        "genre_documentaries", "Documentaries", "documentaries",
                        genreMovieAndTvSources("Documentaries", TmdbCollectionFilters(withGenres = "99"), TmdbCollectionFilters(withGenres = "99"))
                    ),
                    genreFolder(
                        "genre_animated", "Animated", "animated",
                        genreMovieAndTvSources("Animated", TmdbCollectionFilters(withGenres = "16"), TmdbCollectionFilters(withGenres = "16"))
                    ),
                    genreFolder(
                        "genre_bollywood", "Bollywood", "bollywood",
                        genreMovieAndTvSources(
                            "Bollywood",
                            TmdbCollectionFilters(withOriginalLanguage = "hi", withOriginCountry = "IN", voteCountGte = 50),
                            TmdbCollectionFilters(withOriginalLanguage = "hi", withOriginCountry = "IN", voteCountGte = 20)
                        )
                    ),
                    genreFolder(
                        "genre_kdrama", "K-Drama", "k_drama",
                        listOf(
                            TmdbCollectionSource(
                                sourceType = TmdbCollectionSourceType.DISCOVER,
                                title = "Popular K-Drama",
                                mediaType = TmdbCollectionMediaType.TV,
                                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                                filters = TmdbCollectionFilters(withOriginalLanguage = "ko", withOriginCountry = "KR", withGenres = "18")
                            ),
                            TmdbCollectionSource(
                                sourceType = TmdbCollectionSourceType.DISCOVER,
                                title = "Top Rated K-Drama",
                                mediaType = TmdbCollectionMediaType.TV,
                                sortBy = TmdbCollectionSort.VOTE_AVERAGE_DESC.value,
                                filters = TmdbCollectionFilters(withOriginalLanguage = "ko", withOriginCountry = "KR", withGenres = "18", voteCountGte = 50)
                            ),
                            TmdbCollectionSource(
                                sourceType = TmdbCollectionSourceType.DISCOVER,
                                title = "Latest K-Drama",
                                mediaType = TmdbCollectionMediaType.TV,
                                sortBy = TmdbCollectionSort.FIRST_AIR_DATE_DESC.value,
                                filters = TmdbCollectionFilters(withOriginalLanguage = "ko", withOriginCountry = "KR", withGenres = "18", voteCountGte = 10)
                            )
                        )
                    ),
                    genreFolder(
                        "genre_anime", "Anime", "anime",
                        genreMovieAndTvSources(
                            "Anime",
                            TmdbCollectionFilters(withGenres = "16", withOriginalLanguage = "ja"),
                            TmdbCollectionFilters(withGenres = "16", withOriginalLanguage = "ja")
                        ),
                        coverVersion = 2
                    ),
                    genreFolder(
                        "genre_westerns", "Westerns", "westerns",
                        genreMovieAndTvSources("Westerns", TmdbCollectionFilters(withGenres = "37"), TmdbCollectionFilters(withGenres = "37"))
                    ),
                    genreFolder(
                        "genre_sports", "Sports", "sports",
                        genreMovieAndTvSources(
                            "Sports",
                            TmdbCollectionFilters(withKeywords = "6075", voteCountGte = 50),
                            TmdbCollectionFilters(withKeywords = "6075", voteCountGte = 20)
                        )
                    ),
                    genreFolder(
                        "genre_musicals", "Musicals", "musicals",
                        listOf(
                            TmdbCollectionSource(
                                sourceType = TmdbCollectionSourceType.DISCOVER,
                                title = "Popular Musicals",
                                mediaType = TmdbCollectionMediaType.MOVIE,
                                sortBy = TmdbCollectionSort.POPULAR_DESC.value,
                                filters = TmdbCollectionFilters(withGenres = "10402")
                            ),
                            TmdbCollectionSource(
                                sourceType = TmdbCollectionSourceType.DISCOVER,
                                title = "Top Rated Musicals",
                                mediaType = TmdbCollectionMediaType.MOVIE,
                                sortBy = TmdbCollectionSort.VOTE_AVERAGE_DESC.value,
                                filters = TmdbCollectionFilters(withGenres = "10402", voteCountGte = 150)
                            ),
                            TmdbCollectionSource(
                                sourceType = TmdbCollectionSourceType.DISCOVER,
                                title = "Latest Musicals",
                                mediaType = TmdbCollectionMediaType.MOVIE,
                                sortBy = TmdbCollectionSort.RELEASE_DATE_DESC.value,
                                filters = TmdbCollectionFilters(withGenres = "10402", voteCountGte = 20)
                            )
                        )
                    ),
                    genreFolder(
                        "genre_spy", "Spy Thrillers", "spy",
                        genreMovieAndTvSources(
                            "Spy Thrillers",
                            TmdbCollectionFilters(withKeywords = "470", voteCountGte = 50),
                            TmdbCollectionFilters(withKeywords = "470", voteCountGte = 20)
                        )
                    ),
                    genreFolder(
                        "genre_war", "War", "war",
                        genreMovieAndTvSources("War", TmdbCollectionFilters(withGenres = "10752"), TmdbCollectionFilters(withGenres = "10768"))
                    ),
                    genreFolder(
                        "genre_adventure", "Adventure", "adventure",
                        genreMovieAndTvSources("Adventure", TmdbCollectionFilters(withGenres = "12"), TmdbCollectionFilters(withGenres = "10759"))
                    ),
                    genreFolder(
                        "genre_family", "Family", "family",
                        genreMovieAndTvSources("Family", TmdbCollectionFilters(withGenres = "10751"), TmdbCollectionFilters(withGenres = "10751"))
                    ),
                    genreFolder(
                        "genre_history", "History", "history",
                        genreMovieAndTvSources("History", TmdbCollectionFilters(withGenres = "36"), TmdbCollectionFilters(withGenres = "10768|99"))
                    ),
                    genreFolder(
                        "genre_romcom", "Romantic Comedy", "romantic_comedy",
                        genreMovieAndTvSources(
                            "Romantic Comedy",
                            TmdbCollectionFilters(withGenres = "10749,35"),
                            TmdbCollectionFilters(withGenres = "35", withKeywords = "9840", voteCountGte = 20)
                        )
                    )
                )
            )
        )
    }

    val collections: Flow<List<Collection>> =
        profileManager.activeProfileId.flatMapLatest { pid ->
            factory.get(pid, FEATURE).data.map { prefs ->
                resolveCollections(prefs)
            }
        }

    suspend fun setCollections(collections: List<Collection>) {
        store().edit { prefs ->
            prefs[defaultStreamingSeededKey] = true
            if (collections.isEmpty()) {
                prefs.remove(collectionsKey)
            } else {
                prefs[collectionsKey] = gson.toJson(collections.map { it.toSerializable() })
            }
        }
    }

    suspend fun addCollection(collection: Collection) {
        store().edit { prefs ->
            val current = resolveCollections(prefs).toMutableList()
            current.add(collection)
            prefs[defaultStreamingSeededKey] = true
            prefs[collectionsKey] = gson.toJson(current.map { it.toSerializable() })
        }
    }

    suspend fun updateCollection(collection: Collection) {
        store().edit { prefs ->
            val current = resolveCollections(prefs).toMutableList()
            val index = current.indexOfFirst { it.id == collection.id }
            if (index >= 0) {
                current[index] = collection
            }
            prefs[defaultStreamingSeededKey] = true
            prefs[collectionsKey] = gson.toJson(current.map { it.toSerializable() })
        }
    }

    suspend fun removeCollection(collectionId: String) {
        store().edit { prefs ->
            val current = resolveCollections(prefs).toMutableList()
            current.removeAll { it.id == collectionId }
            prefs[defaultStreamingSeededKey] = true
            if (current.isEmpty()) {
                prefs.remove(collectionsKey)
            } else {
                prefs[collectionsKey] = gson.toJson(current.map { it.toSerializable() })
            }
        }
    }

    fun generateId(): String = UUID.randomUUID().toString()

    fun exportToJson(collections: List<Collection>): String {
        return gson.toJson(collections.map { it.toSerializable() })
    }

    fun importFromJson(json: String): List<Collection> {
        return parseCollections(json)
    }

    suspend fun getCurrentCollections(): List<Collection> {
        val prefs = store().data.first()
        return resolveCollections(prefs)
    }

    suspend fun exportCurrentProfileJson(): String? {
        val prefs = store().data.first()
        return prefs[collectionsKey]
    }

    fun validateCollectionsJson(json: String): ValidationResult {
        if (json.isBlank()) return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_empty_input))
        return try {
            val type = object : TypeToken<List<Map<String, Any?>>>() {}.type
            val parsed = gson.fromJson<List<Map<String, Any?>>>(json, type)
                ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_expected_array))
            if (parsed.isEmpty()) return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_empty_array))

            var folderCount = 0
            val validShapes = setOf("POSTER", "LANDSCAPE", "SQUARE", "poster", "wide", "square")

            for ((i, item) in parsed.withIndex()) {
                val id = item["id"] as? String
                if (id.isNullOrBlank()) return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_missing_id, i + 1))
                val title = item["title"] as? String
                    ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_missing_title, id))
                val folders = item["folders"] as? List<*>
                    ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_folders_array, title))

                for ((j, f) in folders.withIndex()) {
                    val folder = f as? Map<*, *>
                        ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_folder_invalid, title, j + 1))
                    val folderId = folder["id"] as? String
                    if (folderId.isNullOrBlank()) return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_folder_missing_id, title, j + 1))
                    val folderTitle = folder["title"] as? String
                        ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_folder_missing_title, title, folderId))
                    val sources = (folder["sources"] as? List<*>) ?: (folder["catalogSources"] as? List<*>)
                        ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_sources_array, title, folderTitle))
                    val shape = folder["tileShape"] as? String
                    if (shape != null && shape !in validShapes) {
                        return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_invalid_tile_shape, title, folderTitle, shape))
                    }
                    for ((k, s) in sources.withIndex()) {
                        val source = s as? Map<*, *>
                            ?: return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_source_invalid, title, folderTitle, k + 1))
                        val provider = (source["provider"] as? String)?.lowercase()
                        val isAddonSource = provider == null || provider == "addon"
                        val isTmdbSource = provider == "tmdb"
                        val isTraktSource = provider == "trakt"
                        if (isAddonSource && (source["addonId"] !is String || source["type"] !is String || source["catalogId"] !is String)) {
                            return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_source_required_fields, title, folderTitle, k + 1))
                        }
                        if (isTmdbSource && source["tmdbSourceType"] !is String) {
                            return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_missing_tmdb_type, title, folderTitle, k + 1))
                        }
                        if (isTraktSource && (source["traktListId"] as? Number)?.toLong() == null) {
                            return ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_missing_trakt_list_id, title, folderTitle, k + 1))
                        }
                    }
                    folderCount++
                }
            }
            ValidationResult(true, collectionCount = parsed.size, folderCount = folderCount)
        } catch (e: Exception) {
            ValidationResult(false, appContext.getString(com.nuvio.tv.R.string.collections_import_error_json_parse, e.message.orEmpty()))
        }
    }

    private fun parseCollections(json: String?): List<Collection> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<SerializableCollection>>() {}.type
            val parsed = gson.fromJson<List<SerializableCollection>>(json, type).orEmpty()
            // Deduplicate by ID at parse level to prevent duplicate LazyColumn keys
            // even if stored data contains duplicates (e.g. from sync or corrupted state).
            parsed.map { it.toDomain() }
                .associateBy { it.id }
                .values.toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @androidx.annotation.Keep
    private data class SerializableCollection(
        val id: String,
        val title: String,
        val backdropImageUrl: String? = null,
        val pinToTop: Boolean = false,
        val focusGlowEnabled: Boolean? = null,
        val viewMode: String = "TABBED_GRID",
        val showAllTab: Boolean = true,
        val folders: List<SerializableFolder> = emptyList()
    )

    @androidx.annotation.Keep
    private data class SerializableFolder(
        val id: String,
        val title: String,
        val coverImageUrl: String? = null,
        val focusGifUrl: String? = null,
        val focusGifEnabled: Boolean? = null,
        val coverEmoji: String? = null,
        val tileShape: String = "SQUARE",
        val hideTitle: Boolean = false,
        val sources: List<SerializableSource>? = null,
        val catalogSources: List<SerializableCatalogSource> = emptyList(),
        val heroBackdropUrl: String? = null,
        val heroVideoUrl: String? = null,
        val titleLogoUrl: String? = null
    )

    @androidx.annotation.Keep
    private data class SerializableSource(
        val provider: String = "addon",
        val addonId: String? = null,
        val type: String? = null,
        val catalogId: String? = null,
        val genre: String? = null,
        val tmdbSourceType: String? = null,
        val title: String? = null,
        val tmdbId: Int? = null,
        val traktListId: Long? = null,
        val mediaType: String? = null,
        val sortBy: String? = null,
        val sortHow: String? = null,
        val filters: SerializableTmdbFilters? = null
    )

    @androidx.annotation.Keep
    private data class SerializableTmdbFilters(
        val withGenres: String? = null,
        val withoutGenres: String? = null,
        val releaseDateGte: String? = null,
        val releaseDateLte: String? = null,
        val voteAverageGte: Double? = null,
        val voteAverageLte: Double? = null,
        val voteCountGte: Int? = null,
        val withOriginalLanguage: String? = null,
        val withOriginCountry: String? = null,
        val withKeywords: String? = null,
        val withoutKeywords: String? = null,
        val withCompanies: String? = null,
        val withoutCompanies: String? = null,
        val withNetworks: String? = null,
        val year: Int? = null,
        val watchRegion: String? = null,
        val withWatchProviders: String? = null,
        val withoutWatchProviders: String? = null
    )

    @androidx.annotation.Keep
    private data class SerializableCatalogSource(
        val addonId: String,
        val type: String,
        val catalogId: String,
        val genre: String? = null
    )

    private fun Collection.toSerializable() = SerializableCollection(
        id = id,
        title = title,
        backdropImageUrl = backdropImageUrl,
        pinToTop = pinToTop,
        focusGlowEnabled = focusGlowEnabled,
        viewMode = viewMode.name,
        showAllTab = showAllTab,
        folders = folders.map { folder ->
            SerializableFolder(
                id = folder.id,
                title = folder.title,
                coverImageUrl = folder.coverImageUrl,
                focusGifUrl = folder.focusGifUrl,
                focusGifEnabled = folder.focusGifEnabled,
                coverEmoji = folder.coverEmoji,
                tileShape = folder.tileShape.name,
                hideTitle = folder.hideTitle,
                heroBackdropUrl = folder.heroBackdropUrl,
                heroVideoUrl = folder.heroVideoUrl,
                titleLogoUrl = folder.titleLogoUrl,
                sources = folder.sources.map { it.toSerializableSource() },
                catalogSources = folder.catalogSources.map { source ->
                    SerializableCatalogSource(
                        addonId = source.addonId,
                        type = source.type,
                        catalogId = source.catalogId,
                        genre = source.genre
                    )
                }
            )
        }
    )

    private fun CollectionSource.toSerializableSource(): SerializableSource {
        return when (this) {
            is AddonCatalogCollectionSource -> SerializableSource(
                provider = "addon",
                addonId = addonId,
                type = type,
                catalogId = catalogId,
                genre = genre
            )
            is TmdbCollectionSource -> SerializableSource(
                provider = "tmdb",
                tmdbSourceType = sourceType.name,
                title = title,
                tmdbId = tmdbId,
                mediaType = mediaType.name,
                sortBy = sortBy,
                filters = filters.toSerializable()
            )
            is TraktCollectionSource -> SerializableSource(
                provider = "trakt",
                title = title,
                traktListId = traktListId,
                mediaType = mediaType.name,
                sortBy = sortBy,
                sortHow = sortHow
            )
        }
    }

    private fun TmdbCollectionFilters.toSerializable() = SerializableTmdbFilters(
        withGenres = withGenres,
        withoutGenres = withoutGenres,
        releaseDateGte = releaseDateGte,
        releaseDateLte = releaseDateLte,
        voteAverageGte = voteAverageGte,
        voteAverageLte = voteAverageLte,
        voteCountGte = voteCountGte,
        withOriginalLanguage = withOriginalLanguage,
        withOriginCountry = withOriginCountry,
        withKeywords = withKeywords,
        withoutKeywords = withoutKeywords,
        withCompanies = withCompanies,
        withoutCompanies = withoutCompanies,
        withNetworks = withNetworks,
        year = year,
        watchRegion = watchRegion,
        withWatchProviders = withWatchProviders,
        withoutWatchProviders = withoutWatchProviders
    )

    private fun SerializableCollection.toDomain() = Collection(
        id = id,
        title = title,
        backdropImageUrl = backdropImageUrl,
        pinToTop = pinToTop,
        focusGlowEnabled = focusGlowEnabled ?: true,
        viewMode = FolderViewMode.fromString(viewMode),
        showAllTab = showAllTab,
        folders = folders.map { folder ->
            CollectionFolder(
                id = folder.id,
                title = folder.title,
                coverImageUrl = folder.coverImageUrl,
                focusGifUrl = folder.focusGifUrl,
                focusGifEnabled = folder.focusGifEnabled ?: true,
                coverEmoji = folder.coverEmoji,
                tileShape = PosterShape.fromString(folder.tileShape),
                hideTitle = folder.hideTitle,
                heroBackdropUrl = folder.heroBackdropUrl,
                heroVideoUrl = folder.heroVideoUrl,
                titleLogoUrl = folder.titleLogoUrl,
                sources = folder.sources?.mapNotNull { it.toDomainSource() }
                    ?: folder.catalogSources.map { source ->
                        AddonCatalogCollectionSource(
                            addonId = source.addonId,
                            type = source.type,
                            catalogId = source.catalogId,
                            genre = source.genre
                        )
                    }
            )
        }
    )

    private fun SerializableSource.toDomainSource(): CollectionSource? {
        return when (provider.lowercase()) {
            "tmdb" -> {
                val type = tmdbSourceType?.let { raw ->
                    runCatching { TmdbCollectionSourceType.valueOf(raw.uppercase()) }.getOrNull()
                } ?: return null
                val sourceSortBy = sortBy?.takeIf { it.isNotBlank() } ?: TmdbCollectionSort.POPULAR_DESC.value
                val normalizedSortBy = if (
                    type in setOf(TmdbCollectionSourceType.LIST, TmdbCollectionSourceType.COLLECTION) &&
                    sourceSortBy == TmdbCollectionSort.POPULAR_DESC.value
                ) {
                    TmdbCollectionSort.ORIGINAL.value
                } else {
                    sourceSortBy
                }
                TmdbCollectionSource(
                    sourceType = type,
                    title = title?.takeIf { it.isNotBlank() } ?: type.name.lowercase().replaceFirstChar { it.uppercase() },
                    tmdbId = tmdbId,
                    mediaType = mediaType?.let { raw ->
                        runCatching { TmdbCollectionMediaType.valueOf(raw.uppercase()) }.getOrNull()
                    } ?: TmdbCollectionMediaType.MOVIE,
                    sortBy = normalizedSortBy,
                    filters = filters?.toDomain() ?: TmdbCollectionFilters()
                )
            }
            "trakt" -> {
                val id = traktListId?.takeIf { it > 0L } ?: return null
                TraktCollectionSource(
                    title = title?.takeIf { it.isNotBlank() }
                        ?: string(R.string.collections_editor_trakt_list_with_id, id),
                    traktListId = id,
                    mediaType = mediaType?.let { raw ->
                        runCatching { TmdbCollectionMediaType.valueOf(raw.uppercase()) }.getOrNull()
                    } ?: TmdbCollectionMediaType.MOVIE,
                    sortBy = TraktListSort.normalize(sortBy),
                    sortHow = TraktSortHow.normalize(sortHow)
                )
            }
            else -> {
                val sourceAddonId = addonId?.takeIf { it.isNotBlank() } ?: return null
                val sourceType = type?.takeIf { it.isNotBlank() } ?: return null
                val sourceCatalogId = catalogId?.takeIf { it.isNotBlank() } ?: return null
                AddonCatalogCollectionSource(
                    addonId = sourceAddonId,
                    type = sourceType,
                    catalogId = sourceCatalogId,
                    genre = genre
                )
            }
        }
    }

    private fun SerializableTmdbFilters.toDomain() = TmdbCollectionFilters(
        withGenres = withGenres,
        withoutGenres = withoutGenres,
        releaseDateGte = releaseDateGte,
        releaseDateLte = releaseDateLte,
        voteAverageGte = voteAverageGte,
        voteAverageLte = voteAverageLte,
        voteCountGte = voteCountGte,
        withOriginalLanguage = withOriginalLanguage,
        withOriginCountry = withOriginCountry,
        withKeywords = withKeywords,
        withoutKeywords = withoutKeywords,
        withCompanies = withCompanies,
        withoutCompanies = withoutCompanies,
        withNetworks = withNetworks,
        year = year,
        watchRegion = watchRegion,
        withWatchProviders = withWatchProviders,
        withoutWatchProviders = withoutWatchProviders
    )
}
