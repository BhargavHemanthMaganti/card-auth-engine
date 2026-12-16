package com.cardauth.engine.authorization;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * An "advice" from the card network: a swipe it decided on our behalf while our engine
 * was down (in ISO 8583 terms, an 0120 authorization advice). We can't change the
 * answer; we can only record it and say whether we'd have agreed.
 *
 * @param request       the original swipe, exactly as the network received it
 * @param approved      the network's stand-in decision
 * @param standInReason the network's reason for a stand-in decline, in plain words
 */
public record StandInAdvice(
        @NotNull @Valid AuthorizationRequest request,
        boolean approved,
        String standInReason) {
}
