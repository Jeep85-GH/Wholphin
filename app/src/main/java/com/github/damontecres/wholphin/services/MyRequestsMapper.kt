package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.model.MediaRequest
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.MyRequestState
import com.github.damontecres.wholphin.data.model.RequestStatus
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import java.time.LocalDate
import java.util.UUID

/**
 * A Seerr request reduced to what is needed to match it with Jellyfin
 */
data class SeerrRequestRef(
    val requestId: Int,
    val tmdbId: Int,
    val type: SeerrItemType,
    val requestedAt: String?,
    val requestStatus: RequestStatus,
    val mediaStatus: SeerrAvailability?,
    val jellyfinItemId: UUID?,
)

/**
 * Pure functions mapping Seerr requests and Jellyfin items to [com.github.damontecres.wholphin.data.model.MyRequestItem]s
 */
object MyRequestsMapper {
    /**
     * Convert the raw requests from a page of results
     *
     * - drops requests made by another user (defensive, the query already filters on it)
     * - drops requests without a TMDB id or with an unsupported media type
     * - keeps only the first request for a given title, since results are sorted newest first
     *
     * @param alreadySeen keys from [key] of requests kept from previous pages, updated in place
     */
    fun toRefs(
        requests: List<MediaRequest>,
        seerrUserId: Int,
        alreadySeen: MutableSet<String> = mutableSetOf(),
    ): List<SeerrRequestRef> =
        requests.mapNotNull { request ->
            val requesterId = request.requestedBy?.id
            if (requesterId != null && requesterId != seerrUserId) return@mapNotNull null
            val media = request.media ?: return@mapNotNull null
            val tmdbId = media.tmdbId ?: return@mapNotNull null
            val type = SeerrItemType.fromString(request.type)
            if (type != SeerrItemType.MOVIE && type != SeerrItemType.TV) return@mapNotNull null
            if (!alreadySeen.add(key(type, tmdbId))) return@mapNotNull null

            val is4k = request.is4k == true
            val jellyfinId =
                if (is4k) {
                    media.jellyfinMediaId4k ?: media.jellyfinMediaId
                } else {
                    media.jellyfinMediaId ?: media.jellyfinMediaId4k
                }
            val mediaStatus = if (is4k) media.status4k ?: media.status else media.status
            SeerrRequestRef(
                requestId = request.id,
                tmdbId = tmdbId,
                type = type,
                requestedAt = request.createdAt,
                requestStatus = RequestStatus.from(request.status),
                mediaStatus = SeerrAvailability.from(mediaStatus),
                jellyfinItemId = jellyfinId?.toUUIDOrNull(),
            )
        }

    fun key(
        type: SeerrItemType,
        tmdbId: Int,
    ) = "${type.name}_$tmdbId"

    /**
     * Whether Seerr believes the media is (at least partly) on the Jellyfin server, so it's worth
     * searching Jellyfin by TMDB id if its Jellyfin id is missing or stale
     */
    fun expectedInLibrary(ref: SeerrRequestRef): Boolean =
        ref.mediaStatus == SeerrAvailability.AVAILABLE ||
            ref.mediaStatus == SeerrAvailability.PARTIALLY_AVAILABLE

    /**
     * Decide the displayed state
     *
     * The Jellyfin server is the source of truth for whether something can be watched: if the item
     * was found there, it's available regardless of what Seerr says (its sync can lag behind).
     */
    fun resolveState(
        ref: SeerrRequestRef,
        foundInJellyfin: Boolean,
    ): MyRequestState {
        if (foundInJellyfin) {
            return if (ref.type == SeerrItemType.TV && ref.mediaStatus != SeerrAvailability.AVAILABLE) {
                MyRequestState.PARTIALLY_AVAILABLE
            } else {
                MyRequestState.AVAILABLE
            }
        }
        return when {
            ref.requestStatus == RequestStatus.DECLINED -> MyRequestState.DECLINED

            ref.requestStatus == RequestStatus.FAILURE -> MyRequestState.FAILED

            expectedInLibrary(ref) -> MyRequestState.NOT_IN_LIBRARY

            ref.mediaStatus == SeerrAvailability.DELETED -> MyRequestState.DELETED

            ref.requestStatus == RequestStatus.PENDING -> MyRequestState.PENDING_APPROVAL

            ref.requestStatus == RequestStatus.APPROVED ||
                ref.requestStatus == RequestStatus.COMPLETED ||
                ref.mediaStatus == SeerrAvailability.PENDING ||
                ref.mediaStatus == SeerrAvailability.PROCESSING -> MyRequestState.PROCESSING

            else -> MyRequestState.UNKNOWN
        }
    }

    /**
     * Build an index from TMDB id to Jellyfin item, for items whose Jellyfin id Seerr doesn't know
     */
    fun tmdbIndex(items: List<BaseItemDto>): Map<Int, BaseItemDto> =
        buildMap {
            items.forEach { item ->
                item.providerIds
                    ?.entries
                    ?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }
                    ?.value
                    ?.toIntOrNull()
                    ?.let { putIfAbsent(it, item) }
            }
        }

    /**
     * Whether a Jellyfin item has the right kind to be the requested media
     */
    fun matchesType(
        item: BaseItemDto,
        type: SeerrItemType,
    ): Boolean =
        when (type) {
            SeerrItemType.MOVIE -> item.type == BaseItemKind.MOVIE
            SeerrItemType.TV -> item.type == BaseItemKind.SERIES
            else -> false
        }

    /**
     * Create the display data for an item found in Jellyfin
     */
    fun discoverItemFromJellyfin(
        ref: SeerrRequestRef,
        item: BaseItemDto,
        posterUrl: String?,
        backdropUrl: String?,
    ): DiscoverItem =
        DiscoverItem(
            id = ref.tmdbId,
            type = ref.type,
            title = item.name,
            subtitle = null,
            overview = item.overview,
            availability = ref.mediaStatus ?: SeerrAvailability.AVAILABLE,
            releaseDate =
                item.premiereDate?.toLocalDate()
                    ?: item.productionYear?.let { LocalDate.of(it, 1, 1) },
            posterUrl = posterUrl,
            backDropUrl = backdropUrl,
            logoUrl = null,
            jellyfinItemId = item.id,
        )

    /**
     * Display data for a request whose details could not be fetched, so it still shows up
     */
    fun placeholderItem(ref: SeerrRequestRef): DiscoverItem =
        DiscoverItem(
            id = ref.tmdbId,
            type = ref.type,
            title = null,
            subtitle = null,
            overview = null,
            availability = ref.mediaStatus ?: SeerrAvailability.UNKNOWN,
            releaseDate = null,
            posterUrl = null,
            backDropUrl = null,
            logoUrl = null,
            jellyfinItemId = null,
        )
}
