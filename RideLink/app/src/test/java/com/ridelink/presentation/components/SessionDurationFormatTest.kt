package com.ridelink.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionDurationFormatTest {

    @Test
    fun formatsSecondsMinutesAndHoursCleanly() {
        assertEquals("00:00", formatDuration(-5L))
        assertEquals("00:00", formatDuration(0L))
        assertEquals("00:09", formatDuration(9L))
        assertEquals("01:05", formatDuration(65L))
        assertEquals("59:59", formatDuration(3599L))
        assertEquals("1:01:01", formatDuration(3661L))
    }
}
