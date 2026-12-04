package com.harkenizer.app.data

/**
 * Represents a single page slice of items for paginated lists.
 */
data class PaginatedSlice<T>(
    val items: List<T>,
    val pageIndex: Int,
    val totalPages: Int,
    val totalItems: Int,
    val startItemNumber: Int,
    val endItemNumber: Int
) {
    val currentPageNumber: Int get() = pageIndex + 1
    val hasPrevious: Boolean get() = pageIndex > 0
    val hasNext: Boolean get() = pageIndex < totalPages - 1
}

/**
 * Helpers for slicing large TODO lists into bounded, UI-friendly pages.
 */
object TodoPagination {
    const val DEFAULT_PAGE_SIZE = 10
    val PAGE_SIZE_OPTIONS = listOf(10, 25, 50)

    fun <T> paginate(
        items: List<T>,
        requestedPage: Int,
        pageSize: Int = DEFAULT_PAGE_SIZE
    ): PaginatedSlice<T> {
        val safePageSize = pageSize.coerceAtLeast(1)
        val totalItems = items.size
        if (totalItems == 0) {
            return PaginatedSlice(
                items = emptyList(),
                pageIndex = 0,
                totalPages = 1,
                totalItems = 0,
                startItemNumber = 0,
                endItemNumber = 0
            )
        }
        val totalPages = (totalItems + safePageSize - 1) / safePageSize
        val safePageIndex = requestedPage.coerceIn(0, totalPages - 1)
        val fromIndex = safePageIndex * safePageSize
        val toIndex = minOf(fromIndex + safePageSize, totalItems)
        return PaginatedSlice(
            items = items.subList(fromIndex, toIndex),
            pageIndex = safePageIndex,
            totalPages = totalPages,
            totalItems = totalItems,
            startItemNumber = fromIndex + 1,
            endItemNumber = toIndex
        )
    }
}
