package com.l413.legendary;

final class LegendaryHolderStatus {
    private LegendaryHolderStatus() {}

    static String resolve(boolean crafted, String stored, String holder, boolean ground, String lastOwner) {
        if (!crafted) return "Not forged";
        if (stored != null) return stored;
        if (holder != null) return "Held by: " + holder;
        if (ground) return "On the ground";
        if (lastOwner != null) return "Last owner: " + lastOwner + " (unconfirmed)";
        return "Holder unknown";
    }
}
