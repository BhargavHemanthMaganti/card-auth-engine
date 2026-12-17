package com.cardauth.engine.authorization;

import java.math.BigDecimal;
import java.util.UUID;

public record NewAuthorization(
        UUID id,
        AuthorizationRequest request,
        boolean approved,
        DeclineReason declineReason,
        long heldMinor,
        String rulesJson,
        BigDecimal decisionMs,
        long availableAfterMinor,
        int holdExpiryDays,
        DecidedBy decidedBy,
        Boolean engineWouldApprove,
        DeclineReason engineDeclineReason,
        long uncoveredMinor) {
}
