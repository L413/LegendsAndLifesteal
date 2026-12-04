package com.l413.legendary;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LegendaryHolderStatusTest {
    @Test
    void showsObservedHolderOrGroundInsteadOfStaleOwner() {
        assertEquals("Held by: Alex", LegendaryHolderStatus.resolve(true, null, "Alex", false, "Steve"));
        assertEquals("On the ground", LegendaryHolderStatus.resolve(true, null, null, true, "Steve"));
    }

    @Test
    void distinguishesUnforgedUnknownAndUnconfirmedOwners() {
        assertEquals("Not forged", LegendaryHolderStatus.resolve(false, null, null, false, "Steve"));
        assertEquals("Holder unknown", LegendaryHolderStatus.resolve(true, null, null, false, null));
        assertEquals("Last owner: Steve (unconfirmed)",
                LegendaryHolderStatus.resolve(true, null, null, false, "Steve"));
    }

    @Test
    void identifiesExistingStashesWithoutReportingALocation() {
        assertEquals("Stashed - Alex (1h 0m left)",
                LegendaryHolderStatus.resolve(true, "Stashed - Alex (1h 0m left)", null, false, "Alex"));
    }
}
