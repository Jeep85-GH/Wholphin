package com.github.damontecres.wholphin.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import com.github.damontecres.wholphin.data.model.MyRequestItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.function.Predicate

/**
 * Fetches one page of results
 *
 * @param page 1-indexed page number
 * @param alreadySeen keys of items returned by previous pages, used to de-duplicate
 */
fun interface MyRequestsPageFetcher {
    suspend fun fetch(
        page: Int,
        alreadySeen: MutableSet<String>,
    ): MyRequestsFetchResult
}

data class MyRequestsFetchResult(
    val items: List<MyRequestItem>,
    val totalPages: Int,
    val totalResults: Int,
)

/**
 * Lazily loads the user's requests page by page as the grid scrolls, similar to [DiscoverRequestList]
 *
 * Because duplicate requests for the same title are dropped, a page can hold fewer items than
 * requested, so pages are fetched until the asked index is loaded and the size is corrected once the
 * last page is reached.
 */
class MyRequestsList(
    private val fetcher: MyRequestsPageFetcher,
    private val scope: CoroutineScope,
) : AbstractList<MyRequestItem?>(),
    BlockingList<MyRequestItem?> {
    private var totalCount by mutableIntStateOf(-1)
    private val items = mutableStateListOf<MyRequestItem>()
    private val seen = mutableSetOf<String>()
    private val mutex = Mutex()
    private var pagesFetched = 0
    private var totalPages = Int.MAX_VALUE

    override val size: Int
        get() = totalCount.coerceAtLeast(0)

    /**
     * Load the first page. Errors are thrown to the caller.
     */
    suspend fun init(): MyRequestsList {
        if (totalCount < 0) fetchUntil(0)
        return this
    }

    override fun get(index: Int): MyRequestItem? {
        if (index in items.indices) return items[index]
        if (index in 0..<size) {
            scope.launch(ExceptionHandler() + WholphinDispatchers.IO) { fetchUntil(index) }
            return null
        }
        throw IndexOutOfBoundsException("$index of $size")
    }

    private suspend fun fetchUntil(index: Int) {
        mutex.withLock {
            while (items.size <= index && pagesFetched < totalPages) {
                val result = fetcher.fetch(pagesFetched + 1, seen)
                pagesFetched++
                totalPages = result.totalPages.coerceAtLeast(pagesFetched)
                items.addAll(result.items)
                totalCount =
                    if (pagesFetched >= totalPages) {
                        items.size
                    } else {
                        // Duplicates already dropped can't come back, so never shrink below what's loaded
                        result.totalResults.coerceAtLeast(items.size)
                    }
            }
        }
    }

    override suspend fun getBlocking(index: Int): MyRequestItem? {
        if (index !in items.indices) fetchUntil(index)
        return items.getOrNull(index)
    }

    override suspend fun indexOfBlocking(predicate: Predicate<MyRequestItem?>): Int {
        init()
        var i = 0
        while (i < size) {
            if (predicate.test(getBlocking(i))) return i
            i++
        }
        return -1
    }
}
