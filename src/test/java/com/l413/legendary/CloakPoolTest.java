package com.l413.legendary;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CloakPoolTest {
    private static final long LIMIT = 960 * 60L;

    @Test
    void drainsAcrossRepeatedStashVisitsAndStopsAtZero() {
        long remaining = CloakPool.advance(LIMIT, 90, LIMIT, true);
        remaining = CloakPool.advance(remaining, 30, LIMIT, false);
        remaining = CloakPool.advance(remaining, 60, LIMIT, true);
        assertEquals(LIMIT - 120, remaining);
        assertEquals(0, CloakPool.advance(remaining, LIMIT, LIMIT, true));
    }

    @Test
    void rechargesAtTheSameRateWithoutExceedingTheCap() {
        assertEquals(120, CloakPool.advance(60, 60, LIMIT, false));
        assertEquals(LIMIT, CloakPool.advance(LIMIT - 1, 60, LIMIT, false));
        assertEquals(LIMIT, CloakPool.advance(LIMIT - 1, Long.MAX_VALUE, LIMIT, false));
    }
}
