package com.cardauth.engine.authorization;

import com.cardauth.engine.card.CardControls;
import com.cardauth.engine.card.CardStatus;
import java.util.UUID;

/** The card as the authorization code needs it, read under a row lock. */
public record LockedCard(
        UUID id,
        UUID companyId,
        String cardholderName,
        String last4,
        CardStatus status,
        CardControls controls,
        String companyCurrency) {
}
