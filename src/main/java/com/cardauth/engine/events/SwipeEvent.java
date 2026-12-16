package com.cardauth.engine.events;

import com.cardauth.engine.authorization.AuthStatus;
import com.cardauth.engine.authorization.DeclineReason;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Sent to the dashboard for every swipe decision and every change to a swipe afterwards. */
public record SwipeEvent(
        String kind,               // authorization, duplicate, capture, reversal, refund, expiry
        UUID authorizationId,
        String networkId,
        UUID cardId,
        String cardLast4,
        String cardholderName,
        UUID companyId,
        String merchantName,
        String mcc,
        long amountMinor,
        String currency,
        Boolean approved,
        DeclineReason declineReason,
        AuthStatus status,
        BigDecimal decisionMs,
        Long availableAfterMinor,
        OffsetDateTime at) {
}
