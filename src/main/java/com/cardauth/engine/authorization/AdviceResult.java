package com.cardauth.engine.authorization;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * What our engine recorded for one decision the card network made while we were down.
 *
 * @param standInApproved     what the network decided (we must honour it)
 * @param engineWouldApprove  what our own rules would have decided; null for an old record
 * @param engineDeclineReason why our engine would have declined, if it would have
 * @param coveredMinor        part of the hold the company could pay for
 * @param uncoveredMinor      part the issuer had to front, because the company was short
 */
public record AdviceResult(
        UUID authorizationId,
        String networkAuthId,
        boolean standInApproved,
        Boolean engineWouldApprove,
        DeclineReason engineDeclineReason,
        long coveredMinor,
        long uncoveredMinor) {

    @JsonProperty("engine_agrees")
    public boolean engineAgrees() {
        return engineWouldApprove != null && engineWouldApprove == standInApproved;
    }
}
