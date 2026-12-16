package com.cardauth.engine.authorization;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The answer to a swipe. A decline is a normal 200 response, not an error.
 * A duplicate swipe gets back exactly this same body.
 */
public record AuthorizationResponse(
        UUID authorizationId,
        boolean approved,
        DeclineReason declineReason,
        long availableAfterMinor,
        BigDecimal decisionMs) {
}
