package com.cardauth.engine.authorization;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Everything the dashboard shows about a swipe. */
public record AuthorizationView(
        UUID id,
        String networkAuthId,
        UUID cardId,
        String cardLast4,
        String cardholderName,
        UUID companyId,
        String companyName,
        long amountMinor,
        String currency,
        String merchantName,
        String mcc,
        String merchantCountry,
        boolean approved,
        AuthStatus status,
        DeclineReason declineReason,
        long heldMinor,
        long capturedMinor,
        long refundedMinor,
        JsonNode rulesEvaluated,
        BigDecimal decisionMs,
        Long availableAfterMinor,
        String decidedBy,
        Boolean engineWouldApprove,
        DeclineReason engineDeclineReason,
        long uncoveredMinor,
        OffsetDateTime expiresAt,
        OffsetDateTime createdAt) {
}
