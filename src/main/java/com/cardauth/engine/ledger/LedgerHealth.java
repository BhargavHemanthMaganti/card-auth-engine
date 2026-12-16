package com.cardauth.engine.ledger;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Proof the books are right, checked live against the database.
 *
 * @param balanced            every ledger entry ever written sums to exactly zero
 * @param noOverdrafts        no company account is below zero
 * @param cachedBalancesMatch every stored balance equals the sum of its entries
 * @param transactions        how many ledger transactions exist
 */
public record LedgerHealth(boolean balanced, boolean noOverdrafts, boolean cachedBalancesMatch, long transactions) {

    @JsonProperty("healthy")
    public boolean healthy() {
        return balanced && noOverdrafts && cachedBalancesMatch;
    }
}
