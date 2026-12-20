package com.github.damontecres.wholphin.util

import com.github.damontecres.wholphin.data.model.MyRequestItem
import com.github.damontecres.wholphin.data.model.MyRequestState
import com.github.damontecres.wholphin.data.model.RequestStatus
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.MyRequestsMapper
import com.github.damontecres.wholphin.services.SeerrRequestRef
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MyRequestsListTest {
    private fun item(id: Int) =
        MyRequestItem(
            requestId = id,
            tmdbId = id,
            type = SeerrItemType.MOVIE,
            requestedAt = null,
            state = MyRequestState.PROCESSING,
            jellyfinItemId = null,
            item =
                MyRequestsMapper.placeholderItem(
                    SeerrRequestRef(id, id, SeerrItemType.MOVIE, null, RequestStatus.APPROVED, null, null),
                ),
        )

    /**
     * Fake server with 3 pages of 2 results, where page 2 only returns 1 item (a duplicate was dropped)
     */
    private class FakeFetcher(
        private val pages: List<List<Int>>,
        private val totalResults: Int,
        private val make: (Int) -> MyRequestItem,
    ) : MyRequestsPageFetcher {
        val fetched = mutableListOf<Int>()

        override suspend fun fetch(
            page: Int,
            alreadySeen: MutableSet<String>,
        ): MyRequestsFetchResult {
            fetched.add(page)
            return MyRequestsFetchResult(pages[page - 1].map(make), pages.size, totalResults)
        }
    }

    @Test
    fun `loads only the first page on init`() =
        runTest {
            val fetcher = FakeFetcher(listOf(listOf(1, 2), listOf(3), listOf(5, 6)), 6, ::item)
            val list = MyRequestsList(fetcher, this).init()
            assertEquals(listOf(1), fetcher.fetched)
            assertEquals(6, list.size)
            assertEquals(1, list.getBlocking(0)?.requestId)
        }

    @Test
    fun `fetches pages in order and fixes the size at the end`() =
        runTest {
            val fetcher = FakeFetcher(listOf(listOf(1, 2), listOf(3), listOf(5, 6)), 6, ::item)
            val list = MyRequestsList(fetcher, this).init()
            // Index 3 needs pages 2 and 3, since page 2 was short
            assertEquals(5, list.getBlocking(3)?.requestId)
            assertEquals(listOf(1, 2, 3), fetcher.fetched)
            assertEquals(5, list.size)
            assertEquals(listOf(1, 2, 3, 5, 6), list.map { it?.requestId })
        }

    @Test
    fun `empty result`() =
        runTest {
            val fetcher = FakeFetcher(listOf(emptyList()), 0, ::item)
            val list = MyRequestsList(fetcher, this).init()
            assertEquals(0, list.size)
            assertEquals(-1, list.indexOfBlocking { true })
        }
}
