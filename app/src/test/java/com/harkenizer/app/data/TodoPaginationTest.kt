package com.harkenizer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoPaginationTest {

    @Test
    fun emptyListReturnsSingleEmptyPage() {
        val slice = TodoPagination.paginate(emptyList<String>(), requestedPage = 3, pageSize = 10)

        assertTrue(slice.items.isEmpty())
        assertEquals(0, slice.pageIndex)
        assertEquals(1, slice.currentPageNumber)
        assertEquals(1, slice.totalPages)
        assertEquals(0, slice.totalItems)
        assertEquals(0, slice.startItemNumber)
        assertEquals(0, slice.endItemNumber)
        assertFalse(slice.hasPrevious)
        assertFalse(slice.hasNext)
    }

    @Test
    fun paginates256ItemsAcrossDefault10ItemPages() {
        val items = (1..256).map { "Todo #$it" }

        val firstPage = TodoPagination.paginate(items, requestedPage = 0)
        assertEquals(26, firstPage.totalPages)
        assertEquals(256, firstPage.totalItems)
        assertEquals(1, firstPage.currentPageNumber)
        assertEquals(1, firstPage.startItemNumber)
        assertEquals(10, firstPage.endItemNumber)
        assertEquals("Todo #1", firstPage.items.first())
        assertEquals("Todo #10", firstPage.items.last())
        assertFalse(firstPage.hasPrevious)
        assertTrue(firstPage.hasNext)

        val middlePage = TodoPagination.paginate(items, requestedPage = 12)
        assertEquals(12, middlePage.pageIndex)
        assertEquals(13, middlePage.currentPageNumber)
        assertEquals(121, middlePage.startItemNumber)
        assertEquals(130, middlePage.endItemNumber)
        assertEquals("Todo #121", middlePage.items.first())
        assertEquals("Todo #130", middlePage.items.last())
        assertTrue(middlePage.hasPrevious)
        assertTrue(middlePage.hasNext)

        val lastPage = TodoPagination.paginate(items, requestedPage = 25)
        assertEquals(25, lastPage.pageIndex)
        assertEquals(26, lastPage.currentPageNumber)
        assertEquals(251, lastPage.startItemNumber)
        assertEquals(256, lastPage.endItemNumber)
        assertEquals(6, lastPage.items.size)
        assertEquals("Todo #251", lastPage.items.first())
        assertEquals("Todo #256", lastPage.items.last())
        assertTrue(lastPage.hasPrevious)
        assertFalse(lastPage.hasNext)
    }

    @Test
    fun clampsOutOfRangePageIndices() {
        val items = (1..25).toList()

        val negative = TodoPagination.paginate(items, requestedPage = -5, pageSize = 10)
        assertEquals(0, negative.pageIndex)
        assertEquals(1, negative.startItemNumber)
        assertEquals(10, negative.endItemNumber)

        val tooHigh = TodoPagination.paginate(items, requestedPage = 99, pageSize = 10)
        assertEquals(2, tooHigh.pageIndex)
        assertEquals(3, tooHigh.totalPages)
        assertEquals(21, tooHigh.startItemNumber)
        assertEquals(25, tooHigh.endItemNumber)
    }

    @Test
    fun supportsCustomPageSizesAndGuardsNonPositivePageSize() {
        val items = (1..60).toList()

        val pageSize25 = TodoPagination.paginate(items, requestedPage = 1, pageSize = 25)
        assertEquals(3, pageSize25.totalPages)
        assertEquals(26, pageSize25.startItemNumber)
        assertEquals(50, pageSize25.endItemNumber)

        val pageSize50 = TodoPagination.paginate(items, requestedPage = 1, pageSize = 50)
        assertEquals(2, pageSize50.totalPages)
        assertEquals(51, pageSize50.startItemNumber)
        assertEquals(60, pageSize50.endItemNumber)

        val safeZeroPageSize = TodoPagination.paginate(items, requestedPage = 0, pageSize = 0)
        assertEquals(60, safeZeroPageSize.totalPages)
        assertEquals(1, safeZeroPageSize.items.size)
        assertEquals(1, safeZeroPageSize.items.first())
    }
}
