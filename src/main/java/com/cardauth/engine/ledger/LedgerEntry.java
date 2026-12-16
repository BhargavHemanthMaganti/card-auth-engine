package com.cardauth.engine.ledger;

import java.util.Objects;
import java.util.UUID;

/**
 * One line of a ledger transaction.
 * Positive = money into the account, negative = money out.
 */
public record LedgerEntry(UUID accountId, long amountMinor) {

    public LedgerEntry {
        Objects.requireNonNull(accountId, "accountId");
        if (amountMinor == 0) {
            throw new IllegalArgumentException("A ledger entry can't be zero");
        }
    }

    public static LedgerEntry in(UUID accountId, long cents) {
        return new LedgerEntry(accountId, cents);
    }

    public static LedgerEntry out(UUID accountId, long cents) {
        return new LedgerEntry(accountId, Math.negateExact(cents));
    }
}
