package com.harkenizer.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoGenerationLevelTest {

    @Test
    fun fromKeyResolvesKnownAndUnknownKeys() {
        assertEquals(TodoGenerationLevel.OFF, TodoGenerationLevel.fromKey("off"))
        assertEquals(TodoGenerationLevel.LOW, TodoGenerationLevel.fromKey("low"))
        assertEquals(TodoGenerationLevel.MEDIUM, TodoGenerationLevel.fromKey("medium"))
        assertEquals(TodoGenerationLevel.HIGH, TodoGenerationLevel.fromKey("high"))
        assertEquals(TodoGenerationLevel.MEDIUM, TodoGenerationLevel.fromKey(null))
        assertEquals(TodoGenerationLevel.MEDIUM, TodoGenerationLevel.fromKey("unexpected"))
    }

    @Test
    fun fromSliderIndexClampsOutOfRangeValues() {
        assertEquals(TodoGenerationLevel.OFF, TodoGenerationLevel.fromSliderIndex(-3))
        assertEquals(TodoGenerationLevel.OFF, TodoGenerationLevel.fromSliderIndex(0))
        assertEquals(TodoGenerationLevel.LOW, TodoGenerationLevel.fromSliderIndex(1))
        assertEquals(TodoGenerationLevel.MEDIUM, TodoGenerationLevel.fromSliderIndex(2))
        assertEquals(TodoGenerationLevel.HIGH, TodoGenerationLevel.fromSliderIndex(3))
        assertEquals(TodoGenerationLevel.HIGH, TodoGenerationLevel.fromSliderIndex(10))
    }

    @Test
    fun enabledFlagAndMonotonicLimitsAreConsistent() {
        assertFalse(TodoGenerationLevel.OFF.isEnabled)
        assertTrue(TodoGenerationLevel.LOW.isEnabled)
        assertTrue(TodoGenerationLevel.MEDIUM.isEnabled)
        assertTrue(TodoGenerationLevel.HIGH.isEnabled)

        assertEquals(0, TodoGenerationLevel.OFF.maxRecordingTodos)
        assertEquals(0, TodoGenerationLevel.OFF.maxDigestTodos(DigestPeriodType.DAILY))
        assertEquals(0, TodoGenerationLevel.OFF.maxDigestTodos(DigestPeriodType.WEEKLY))

        assertTrue(
            TodoGenerationLevel.OFF.maxRecordingTodos < TodoGenerationLevel.LOW.maxRecordingTodos &&
                TodoGenerationLevel.LOW.maxRecordingTodos < TodoGenerationLevel.MEDIUM.maxRecordingTodos &&
                TodoGenerationLevel.MEDIUM.maxRecordingTodos < TodoGenerationLevel.HIGH.maxRecordingTodos
        )
        assertTrue(
            TodoGenerationLevel.OFF.maxDigestTodos(DigestPeriodType.DAILY) < TodoGenerationLevel.LOW.maxDigestTodos(DigestPeriodType.DAILY) &&
                TodoGenerationLevel.LOW.maxDigestTodos(DigestPeriodType.DAILY) < TodoGenerationLevel.MEDIUM.maxDigestTodos(DigestPeriodType.DAILY) &&
                TodoGenerationLevel.MEDIUM.maxDigestTodos(DigestPeriodType.DAILY) < TodoGenerationLevel.HIGH.maxDigestTodos(DigestPeriodType.DAILY)
        )
        assertTrue(
            TodoGenerationLevel.OFF.maxDigestTodos(DigestPeriodType.WEEKLY) < TodoGenerationLevel.LOW.maxDigestTodos(DigestPeriodType.WEEKLY) &&
                TodoGenerationLevel.LOW.maxDigestTodos(DigestPeriodType.WEEKLY) < TodoGenerationLevel.MEDIUM.maxDigestTodos(DigestPeriodType.WEEKLY) &&
                TodoGenerationLevel.MEDIUM.maxDigestTodos(DigestPeriodType.WEEKLY) < TodoGenerationLevel.HIGH.maxDigestTodos(DigestPeriodType.WEEKLY)
        )
    }
}
