package com.cardauth.engine.card;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A card with its rules and how much it has spent this month. What the API returns. */
public record Card(
        UUID id,
        UUID companyId,
        String cardholderName,
        String last4,
        CardStatus status,
        CardControls controls,
        long spentThisMonthMinor,
        OffsetDateTime createdAt) {
}
