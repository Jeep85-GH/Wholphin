package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.RequestApi
import com.github.damontecres.wholphin.api.seerr.infrastructure.ClientException
import com.github.damontecres.wholphin.api.seerr.model.UserUserIdRequestsGet200Response
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.MyRequestItem
import com.github.damontecres.wholphin.data.model.MyRequestsFilter
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.util.SEERR_PAGE_SIZE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Thrown when the user's requests can't be listed because Seerr is not set up for the current user
 */
class SeerrNotConfiguredException : IllegalStateException("Seerr is not configured")

/**
 * One page of the current user's requests
 */
data class MyRequestsPage(
    val items: List<MyRequestItem>,
    val totalPages: Int,
    val totalResults: Int,
)

/**
 * Lists the Seerr requests made by the current user and matches them with Jellyfin items
 *
 * Per page of requests, this makes one Seerr call and one Jellyfin call. Details from Seerr/TMDB are
 * only fetched for requests that aren't in the Jellyfin library, and are cached in memory.
 */
@Singleton
class MyRequestsService
    @Inject
    constructor(
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val seerrService: SeerrService,
        private val seerrServerRepository: SeerrServerRepository,
        private val imageUrlService: ImageUrlService,
    ) {
        private val detailsCache = ConcurrentHashMap<String, DiscoverItem>()
        private val tmdbIndexCache = ConcurrentHashMap<SeerrItemType, TimedIndex>()
        private val tmdbIndexMutex = Mutex()
        private val detailsSemaphore = Semaphore(3)

        @Volatile
        private var cacheUserId: UUID? = null

        /**
         * Clear in-memory caches, for example when the user switches
         */
        fun clearCache() {
            detailsCache.clear()
            tmdbIndexCache.clear()
        }

        /**
         * Get one page of requests
         *
         * @param page 1-indexed page number
         * @param alreadySeen keys of titles already returned by previous pages, to de-duplicate
         */
        suspend fun fetchPage(
            type: SeerrItemType,
            filter: MyRequestsFilter,
            page: Int,
            alreadySeen: MutableSet<String>,
            pageSize: Int = SEERR_PAGE_SIZE,
        ): MyRequestsPage {
            if (!seerrServerRepository.active.first()) throw SeerrNotConfiguredException()
            // Library access differs between users, so never reuse another user's cache
            val jellyfinUserId = serverRepository.currentUser?.id
            if (jellyfinUserId != cacheUserId) {
                clearCache()
                cacheUserId = jellyfinUserId
            }
            val seerrUserId = seerrServerRepository.currentUserId.first() ?: throw SeerrNotConfiguredException()

            val response = withReauthentication { fetchRequests(type, filter, page, pageSize, seerrUserId) }
            val refs = MyRequestsMapper.toRefs(response.results.orEmpty(), seerrUserId, alreadySeen)

            val jellyfinItems = findInJellyfin(refs)
            val items =
                coroutineScope {
                    refs
                        .map { ref ->
                            async {
                                val jfItem = jellyfinItems[ref.requestId]
                                val state = MyRequestsMapper.resolveState(ref, jfItem != null)
                                val display =
                                    if (jfItem != null) {
                                        MyRequestsMapper.discoverItemFromJellyfin(
                                            ref = ref,
                                            item = jfItem,
                                            posterUrl = imageUrlService.getItemImageUrl(jfItem.id, ImageType.PRIMARY),
                                            backdropUrl = imageUrlService.getItemImageUrl(jfItem.id, ImageType.BACKDROP),
                                        )
                                    } else {
                                        // Don't link to a Jellyfin item that doesn't exist anymore
                                        fetchDetails(ref).copy(jellyfinItemId = null)
                                    }
                                MyRequestItem(
                                    requestId = ref.requestId,
                                    tmdbId = ref.tmdbId,
                                    type = ref.type,
                                    requestedAt = ref.requestedAt,
                                    state = state,
                                    jellyfinItemId = jfItem?.id,
                                    item = display,
                                    resumeMs = jfItem?.userData?.playbackPositionTicks?.div(TICKS_PER_MS) ?: 0L,
                                )
                            }
                        }.awaitAll()
                }
            val pageInfo = response.pageInfo
            return MyRequestsPage(
                items = items,
                totalPages = pageInfo?.pages ?: page,
                totalResults = pageInfo?.results ?: items.size,
            )
        }

        private suspend fun fetchRequests(
            type: SeerrItemType,
            filter: MyRequestsFilter,
            page: Int,
            pageSize: Int,
            seerrUserId: Int,
        ): UserUserIdRequestsGet200Response =
            seerrService.api.requestApi.requestGet(
                take = pageSize,
                skip = (page - 1) * pageSize,
                filter =
                    when (filter) {
                        MyRequestsFilter.ALL -> RequestApi.FilterRequestGet.ALL
                        MyRequestsFilter.AVAILABLE -> RequestApi.FilterRequestGet.AVAILABLE
                        MyRequestsFilter.IN_PROGRESS -> RequestApi.FilterRequestGet.UNAVAILABLE
                    },
                sort = RequestApi.SortRequestGet.ADDED,
                sortDirection = RequestApi.SortDirectionRequestGet.DESC,
                // Always filter on the current user, even for admins who could see everyone's requests
                requestedBy = seerrUserId,
                mediaType =
                    when (type) {
                        SeerrItemType.TV -> RequestApi.MediaTypeRequestGet.TV
                        else -> RequestApi.MediaTypeRequestGet.MOVIE
                    },
            )

        /**
         * If the Seerr session expired, log in again once and retry
         */
        private suspend fun <T> withReauthentication(block: suspend () -> T): T =
            try {
                block.invoke()
            } catch (ex: ClientException) {
                if ((ex.statusCode == 401 || ex.statusCode == 403) && seerrServerRepository.reauthenticate()) {
                    Timber.i("Seerr session renewed, retrying")
                    block.invoke()
                } else {
                    throw ex
                }
            }

        /**
         * Find the Jellyfin items for the given requests
         *
         * @return map of request id to Jellyfin item
         */
        private suspend fun findInJellyfin(refs: List<SeerrRequestRef>): Map<Int, BaseItemDto> {
            val userId = serverRepository.currentUser?.id
            val result = mutableMapOf<Int, BaseItemDto>()

            // 1. A single query for all the Jellyfin ids that Seerr knows about
            val ids = refs.mapNotNull { it.jellyfinItemId }.distinct()
            if (ids.isNotEmpty()) {
                val byId =
                    api.libraryApi
                        .getItems(
                            GetItemsRequest(
                                userId = userId,
                                ids = ids,
                                fields = listOf(ItemFields.OVERVIEW, ItemFields.PROVIDER_IDS),
                                enableUserData = true,
                                enableTotalRecordCount = false,
                            ),
                        ).content.items
                        .associateBy { it.id }
                refs.forEach { ref ->
                    ref.jellyfinItemId
                        ?.let { byId[it] }
                        ?.takeIf { MyRequestsMapper.matchesType(it, ref.type) }
                        ?.let { result[ref.requestId] = it }
                }
            }

            // 2. Seerr thinks it's available but the id is missing or stale: look up by TMDB id
            val missing = refs.filter { it.requestId !in result && MyRequestsMapper.expectedInLibrary(it) }
            if (missing.isNotEmpty()) {
                missing.groupBy { it.type }.forEach { (type, typeRefs) ->
                    val index = tmdbIndex(type, userId)
                    typeRefs.forEach { ref -> index[ref.tmdbId]?.let { result[ref.requestId] = it } }
                }
            }
            return result
        }

        /**
         * Index of the library's movies or series by TMDB id. Built only when needed and kept for a
         * few minutes, since it lists the whole library (ids & provider ids only).
         */
        private suspend fun tmdbIndex(
            type: SeerrItemType,
            userId: UUID?,
        ): Map<Int, BaseItemDto> =
            tmdbIndexMutex.withLock {
                tmdbIndexCache[type]
                    ?.takeIf { it.created.elapsedNow() < INDEX_TTL }
                    ?.let { return@withLock it.index }
                val kind = type.baseItemKind ?: return@withLock emptyMap()
                val items =
                    api.libraryApi
                        .getItems(
                            GetItemsRequest(
                                userId = userId,
                                includeItemTypes = listOf(kind),
                                recursive = true,
                                hasTmdbId = true,
                                fields = listOf(ItemFields.OVERVIEW, ItemFields.PROVIDER_IDS),
                                enableImages = false,
                                enableUserData = false,
                                enableTotalRecordCount = false,
                            ),
                        ).content.items
                val index = MyRequestsMapper.tmdbIndex(items)
                tmdbIndexCache[type] = TimedIndex(index, TimeSource.Monotonic.markNow())
                index
            }

        /**
         * Title, poster, etc from Seerr for a request that isn't in the library
         */
        private suspend fun fetchDetails(ref: SeerrRequestRef): DiscoverItem {
            val key = MyRequestsMapper.key(ref.type, ref.tmdbId)
            detailsCache[key]?.let { return it.copy(availability = ref.mediaStatus ?: it.availability) }
            return try {
                detailsSemaphore
                    .withPermit {
                        withReauthentication {
                            when (ref.type) {
                                SeerrItemType.TV -> {
                                    seerrService.createDiscoverItem(seerrService.api.tvApi.tvTvIdGet(tvId = ref.tmdbId))
                                }

                                else -> {
                                    seerrService.createDiscoverItem(
                                        seerrService.api.moviesApi.movieMovieIdGet(movieId = ref.tmdbId),
                                    )
                                }
                            }
                        }
                    }.also { detailsCache[key] = it }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "Could not fetch details for %s", key)
                MyRequestsMapper.placeholderItem(ref)
            }
        }

        private data class TimedIndex(
            val index: Map<Int, BaseItemDto>,
            val created: TimeSource.Monotonic.ValueTimeMark,
        )

        companion object {
            private val INDEX_TTL = 10.minutes
            private const val TICKS_PER_MS = 10_000L
        }
    }
