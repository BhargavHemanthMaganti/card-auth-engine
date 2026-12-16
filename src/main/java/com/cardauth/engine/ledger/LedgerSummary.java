package com.cardauth.engine.ledger;

/**
 * Where all the money is right now, for the dashboard's money-flow map.
 *
 * @param fundingSourceMinor      negative: everything paid in by companies so far
 * @param companiesAvailableMinor all companies' spendable money
 * @param companiesHeldMinor      set aside for approved swipes not charged yet
 * @param networkSettlementMinor  charged and owed to merchants (net of refunds)
 * @param standInExposureMinor    negative: money the issuer fronted during outages
 */
public record LedgerSummary(
        long fundingSourceMinor,
        long companiesAvailableMinor,
        long companiesHeldMinor,
        long networkSettlementMinor,
        long standInExposureMinor) {
}
