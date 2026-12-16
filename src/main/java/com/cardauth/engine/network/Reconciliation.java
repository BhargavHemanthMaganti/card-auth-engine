package com.cardauth.engine.network;

import com.cardauth.engine.authorization.DeclineReason;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The catch-up report after an outage: every decision the card network made on our
 * behalf, compared with what our own engine would have decided.
 *
 * @param synced                 decisions recorded
 * @param approvedByNetwork      of which approved (we must honour these)
 * @param declinedByNetwork      of which declined
 * @param engineAgreed           our engine would have made the same call
 * @param engineWouldHaveDeclined network approved, our engine would have declined
 * @param engineWouldHaveApproved network declined, our engine would have approved (lost sales)
 * @param frontedMinor           money the issuer had to front because companies were short
 * @param wouldHaveDeclinedFor   why our engine would have declined, with counts
 * @param mismatches             the disagreements, newest first (up to 50)
 * @param failed                 decisions that couldn't be recorded (e.g. the card was deleted)
 */
public record Reconciliation(
        OffsetDateTime offlineSince,
        OffsetDateTime syncedAt,
        int synced,
        int approvedByNetwork,
        int declinedByNetwork,
        int engineAgreed,
        int engineWouldHaveDeclined,
        int engineWouldHaveApproved,
        long frontedMinor,
        Map<String, Integer> wouldHaveDeclinedFor,
        List<Mismatch> mismatches,
        int failed) {

    public record Mismatch(
            UUID authorizationId,
            String networkAuthId,
            String merchantName,
            long amountMinor,
            String cardLast4,
            String cardholderName,
            boolean networkApproved,
            boolean engineWouldApprove,
            DeclineReason engineDeclineReason,
            long uncoveredMinor) {
    }
}
