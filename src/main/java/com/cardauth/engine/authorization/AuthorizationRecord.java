package com.cardauth.engine.authorization;

import java.util.UUID;

/** An authorization's money state, read under a row lock for captures, reversals, refunds, expiry. */
public record AuthorizationRecord(
        UUID id,
        UUID cardId,
        UUID companyId,
        long amountMinor,
        String currency,
        AuthStatus status,
        long heldMinor,
        long capturedMinor,
        long refundedMinor,
        long uncoveredMinor) {
}
