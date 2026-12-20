package com.github.damontecres.wholphin.data.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.ui.detail.CardGridItem
import com.github.damontecres.wholphin.ui.nav.Destination
import java.util.UUID

/**
 * What the user can do with one of their own Seerr requests, combining the Seerr request & media
 * statuses with whether the item was actually found on the Jellyfin server
 */
enum class MyRequestState(
    @param:StringRes val labelRes: Int,
) {
    AVAILABLE(R.string.my_requests_state_available),
    PARTIALLY_AVAILABLE(R.string.my_requests_state_partially_available),
    PENDING_APPROVAL(R.string.my_requests_state_pending_approval),
    PROCESSING(R.string.my_requests_state_processing),
    DECLINED(R.string.my_requests_state_declined),
    FAILED(R.string.my_requests_state_failed),

    /**
     * Seerr reports the media as available, but it could not be found on the Jellyfin server
     */
    NOT_IN_LIBRARY(R.string.my_requests_state_not_in_library),
    DELETED(R.string.my_requests_state_deleted),
    UNKNOWN(R.string.my_requests_state_unknown),
    ;

    /**
     * Whether the item exists in Jellyfin and can be played
     */
    val inLibrary: Boolean get() = this == AVAILABLE || this == PARTIALLY_AVAILABLE
}

/**
 * Server side filter for the user's requests. Values map to Seerr's `filter` query parameter.
 *
 * See https://github.com/seerr-team/seerr/blob/develop/server/routes/request.ts
 */
enum class MyRequestsFilter(
    val apiValue: String,
    @param:StringRes val labelRes: Int,
) {
    /** All requests, including declined & failed ones */
    ALL("all", R.string.my_requests_filter_all),

    /** Completed requests whose media is available */
    AVAILABLE("available", R.string.my_requests_filter_available),

    /** Pending or approved requests whose media is not fully available yet */
    IN_PROGRESS("unavailable", R.string.my_requests_filter_in_progress),
}

/**
 * One of the current user's Seerr requests, ready to display
 *
 * @param item display data: from Jellyfin if [state] is in the library, otherwise from Seerr/TMDB
 */
@Stable
data class MyRequestItem(
    val requestId: Int,
    val tmdbId: Int,
    val type: SeerrItemType,
    val requestedAt: String?,
    val state: MyRequestState,
    val jellyfinItemId: UUID?,
    val item: DiscoverItem,
    val resumeMs: Long = 0L,
) : CardGridItem {
    override val gridId: String get() = requestId.toString()
    override val playable: Boolean get() = type == SeerrItemType.MOVIE && jellyfinItemId != null && state.inLibrary
    override val sortName: String get() = item.title ?: ""

    val destination: Destination
        get() {
            val kind = type.baseItemKind
            return if (jellyfinItemId != null && kind != null && state.inLibrary) {
                Destination.MediaItem(itemId = jellyfinItemId, type = kind)
            } else {
                Destination.DiscoveredItem(item)
            }
        }
}
