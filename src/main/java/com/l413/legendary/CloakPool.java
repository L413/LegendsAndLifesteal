package com.l413.legendary;

final class CloakPool {
    private CloakPool() {}

    static long advance(long remaining, long elapsed, long limit, boolean stashed) {
        long current = Math.max(0, Math.min(remaining, limit));
        long seconds = Math.max(0, elapsed);
        return stashed ? current - Math.min(current, seconds)
                : current + Math.min(limit - current, seconds);
    }
}
