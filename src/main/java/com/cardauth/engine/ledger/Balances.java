package com.cardauth.engine.ledger;

/** A company's balances, in cents. */
public record Balances(long availableMinor, long heldMinor, String currency) {
}
