package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.api.seerr.infrastructure.Serializer
import com.github.damontecres.wholphin.api.seerr.model.UserUserIdRequestsGet200Response
import com.github.damontecres.wholphin.data.model.MyRequestItem
import com.github.damontecres.wholphin.data.model.MyRequestState
import com.github.damontecres.wholphin.data.model.RequestStatus
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.ui.nav.Destination
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MyRequestsMapperTest {
    private val me = 7
    private val jfMovieId = "0f5e7a3c2b1d4e6f8a9b0c1d2e3f4a5b"
    private val jfMovie4kId = "1a2b3c4d5e6f40718293a4b5c6d7e8f9"

    /**
     * Simulated response of GET /api/v1/request?requestedBy=7, as returned by Seerr
     */
    private val response =
        """
        {
          "pageInfo": {"pages": 2, "pageSize": 20, "results": 27, "page": 1},
          "results": [
            {
              "id": 101, "status": 5, "type": "movie", "is4k": false,
              "createdAt": "2026-12-01T10:00:00.000Z",
              "requestedBy": {"id": 7, "email": "me@example.com"},
              "media": {"id": 1, "tmdbId": 550, "status": 5, "jellyfinMediaId": "$jfMovieId"}
            },
            {
              "id": 102, "status": 1, "type": "tv", "is4k": false,
              "createdAt": "2026-11-30T10:00:00.000Z",
              "requestedBy": {"id": 7},
              "media": {"id": 2, "tmdbId": 1399, "status": 2}
            },
            {
              "id": 103, "status": 2, "type": "movie",
              "requestedBy": {"id": 42},
              "media": {"id": 3, "tmdbId": 603, "status": 3}
            },
            {
              "id": 104, "status": 2, "type": "movie",
              "requestedBy": {"id": 7},
              "media": {"id": 1, "tmdbId": 550, "status": 5}
            },
            {
              "id": 105, "status": 2, "type": "movie",
              "requestedBy": {"id": 7}
            },
            {
              "id": 106, "status": 2, "type": "movie", "is4k": true,
              "requestedBy": {"id": 7},
              "media": {"id": 4, "tmdbId": 27205, "status": 5, "status4k": 3,
                        "jellyfinMediaId": "$jfMovieId", "jellyfinMediaId4k": "$jfMovie4kId"}
            },
            {
              "id": 107, "status": 3, "type": "tv",
              "requestedBy": {"id": 7},
              "media": {"id": 5, "tmdbId": 1396, "status": 1},
              "someNewField": "ignored"
            }
          ]
        }
        """.trimIndent()

    private fun parse(json: String = response) =
        Serializer.kotlinxSerializationJson
            .decodeFromString<UserUserIdRequestsGet200Response>(json)
            .results
            .orEmpty()

    private fun ref(
        type: SeerrItemType = SeerrItemType.MOVIE,
        requestStatus: RequestStatus = RequestStatus.APPROVED,
        mediaStatus: SeerrAvailability? = SeerrAvailability.PROCESSING,
    ) = SeerrRequestRef(
        requestId = 1,
        tmdbId = 10,
        type = type,
        requestedAt = null,
        requestStatus = requestStatus,
        mediaStatus = mediaStatus,
        jellyfinItemId = null,
    )

    @Test
    fun `keeps only the current user's requests with a known title, once each`() {
        val refs = MyRequestsMapper.toRefs(parse(), me)
        // 103 is another user, 104 duplicates 101, 105 has no media
        assertEquals(listOf(101, 102, 106, 107), refs.map { it.requestId })
    }

    @Test
    fun `maps types, statuses and Jellyfin ids`() {
        val refs = MyRequestsMapper.toRefs(parse(), me).associateBy { it.requestId }

        val movie = refs.getValue(101)
        assertEquals(SeerrItemType.MOVIE, movie.type)
        assertEquals(550, movie.tmdbId)
        assertEquals(RequestStatus.COMPLETED, movie.requestStatus)
        assertEquals(SeerrAvailability.AVAILABLE, movie.mediaStatus)
        assertEquals(UUID.fromString("0f5e7a3c-2b1d-4e6f-8a9b-0c1d2e3f4a5b"), movie.jellyfinItemId)
        assertEquals("2026-12-01T10:00:00.000Z", movie.requestedAt)

        val tv = refs.getValue(102)
        assertEquals(SeerrItemType.TV, tv.type)
        assertEquals(RequestStatus.PENDING, tv.requestStatus)
        assertNull(tv.jellyfinItemId)
    }

    @Test
    fun `4K requests use the 4K status and Jellyfin id`() {
        val ref = MyRequestsMapper.toRefs(parse(), me).first { it.requestId == 106 }
        assertEquals(SeerrAvailability.PROCESSING, ref.mediaStatus)
        assertEquals(UUID.fromString("1a2b3c4d-5e6f-4071-8293-a4b5c6d7e8f9"), ref.jellyfinItemId)
    }

    @Test
    fun `de-duplicates across pages`() {
        val seen = mutableSetOf<String>()
        MyRequestsMapper.toRefs(parse(), me, seen)
        val secondPage =
            """
            {"pageInfo": {"pages": 2, "results": 27, "page": 2},
             "results": [
               {"id": 201, "status": 2, "type": "movie", "requestedBy": {"id": 7},
                "media": {"tmdbId": 550, "status": 5}},
               {"id": 202, "status": 2, "type": "movie", "requestedBy": {"id": 7},
                "media": {"tmdbId": 680, "status": 3}}
             ]}
            """.trimIndent()
        val refs = MyRequestsMapper.toRefs(parse(secondPage), me, seen)
        assertEquals(listOf(202), refs.map { it.requestId })
    }

    @Test
    fun `found in Jellyfin is available even if Seerr lags behind`() {
        assertEquals(
            MyRequestState.AVAILABLE,
            MyRequestsMapper.resolveState(ref(mediaStatus = SeerrAvailability.PROCESSING), true),
        )
        assertEquals(
            MyRequestState.AVAILABLE,
            MyRequestsMapper.resolveState(ref(requestStatus = RequestStatus.DECLINED), true),
        )
    }

    @Test
    fun `series in Jellyfin but not complete is partially available`() {
        assertEquals(
            MyRequestState.PARTIALLY_AVAILABLE,
            MyRequestsMapper.resolveState(
                ref(type = SeerrItemType.TV, mediaStatus = SeerrAvailability.PARTIALLY_AVAILABLE),
                true,
            ),
        )
        assertEquals(
            MyRequestState.AVAILABLE,
            MyRequestsMapper.resolveState(ref(type = SeerrItemType.TV, mediaStatus = SeerrAvailability.AVAILABLE), true),
        )
    }

    @Test
    fun `states of requests not in Jellyfin`() {
        fun state(
            request: RequestStatus,
            media: SeerrAvailability?,
        ) = MyRequestsMapper.resolveState(ref(requestStatus = request, mediaStatus = media), false)

        assertEquals(MyRequestState.PENDING_APPROVAL, state(RequestStatus.PENDING, SeerrAvailability.PENDING))
        assertEquals(MyRequestState.PROCESSING, state(RequestStatus.APPROVED, SeerrAvailability.PROCESSING))
        assertEquals(MyRequestState.PROCESSING, state(RequestStatus.APPROVED, SeerrAvailability.UNKNOWN))
        assertEquals(MyRequestState.DECLINED, state(RequestStatus.DECLINED, SeerrAvailability.UNKNOWN))
        assertEquals(MyRequestState.FAILED, state(RequestStatus.FAILURE, SeerrAvailability.PROCESSING))
        // Seerr says available, but it was removed from Jellyfin (or not scanned yet)
        assertEquals(MyRequestState.NOT_IN_LIBRARY, state(RequestStatus.COMPLETED, SeerrAvailability.AVAILABLE))
        assertEquals(MyRequestState.DELETED, state(RequestStatus.COMPLETED, SeerrAvailability.DELETED))
        assertEquals(MyRequestState.UNKNOWN, state(RequestStatus.UNKNOWN, null))
    }

    @Test
    fun `only available media is searched by TMDB id`() {
        assertTrue(MyRequestsMapper.expectedInLibrary(ref(mediaStatus = SeerrAvailability.AVAILABLE)))
        assertTrue(MyRequestsMapper.expectedInLibrary(ref(mediaStatus = SeerrAvailability.PARTIALLY_AVAILABLE)))
        assertFalse(MyRequestsMapper.expectedInLibrary(ref(mediaStatus = SeerrAvailability.PROCESSING)))
        assertFalse(MyRequestsMapper.expectedInLibrary(ref(mediaStatus = null)))
    }

    @Test
    fun `TMDB index from Jellyfin provider ids`() {
        val a = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE, providerIds = mapOf("Tmdb" to "550"))
        val b = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE, providerIds = mapOf("tmdb" to "680"))
        val noTmdb = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE, providerIds = mapOf("Imdb" to "tt1"))
        val invalid = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE, providerIds = mapOf("Tmdb" to "x"))
        val index = MyRequestsMapper.tmdbIndex(listOf(a, b, noTmdb, invalid))
        assertEquals(mapOf(550 to a, 680 to b), index)
    }

    @Test
    fun `Jellyfin item kind must match the request type`() {
        val movie = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.MOVIE)
        val series = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.SERIES)
        assertTrue(MyRequestsMapper.matchesType(movie, SeerrItemType.MOVIE))
        assertFalse(MyRequestsMapper.matchesType(series, SeerrItemType.MOVIE))
        assertTrue(MyRequestsMapper.matchesType(series, SeerrItemType.TV))
    }

    @Test
    fun `display data from Jellyfin and navigation`() {
        val jfId = UUID.randomUUID()
        val dto =
            BaseItemDto(id = jfId, type = BaseItemKind.MOVIE, name = "Fight Club", productionYear = 1999)
        val r = ref(requestStatus = RequestStatus.COMPLETED, mediaStatus = SeerrAvailability.AVAILABLE)
        val display = MyRequestsMapper.discoverItemFromJellyfin(r, dto, "poster", "backdrop")
        assertEquals("Fight Club", display.title)
        assertEquals(1999, display.releaseDate?.year)
        assertEquals(jfId, display.jellyfinItemId)

        val available =
            MyRequestItem(1, 10, SeerrItemType.MOVIE, null, MyRequestState.AVAILABLE, jfId, display)
        assertTrue(available.playable)
        assertEquals(Destination.MediaItem(itemId = jfId, type = BaseItemKind.MOVIE), available.destination)

        val pending =
            MyRequestItem(
                2,
                11,
                SeerrItemType.MOVIE,
                null,
                MyRequestState.PENDING_APPROVAL,
                null,
                MyRequestsMapper.placeholderItem(r),
            )
        assertFalse(pending.playable)
        assertTrue(pending.destination is Destination.DiscoveredItem)
    }
}
