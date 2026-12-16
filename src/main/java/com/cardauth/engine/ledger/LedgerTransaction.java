package com.cardauth.engine.ledger;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A single money movement: two or more entries that add up to exactly zero.
 *
 * <p>This is checked here, so a mistake fails fast with a clear message,
 * and again by Postgres at commit time, so a bug can never corrupt the books.
 */
public record LedgerTransaction(
        TransactionKind kind,
        UUID referenceId,
        String description,
        String currency,
        List<LedgerEntry> entries) {

    public LedgerTransaction {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(entries, "entries");
        entries = List.copyOf(entries);

        if (!currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Currency must be a 3-letter code, got: " + currency);
        }
        if (entries.size() < 2) {
            throw new IllegalArgumentException("A ledger transaction needs at least two entries");
        }
        long sum = 0;
        for (LedgerEntry entry : entries) {
            sum = Math.addExact(sum, entry.amountMinor());
        }
        if (sum != 0) {
            throw new IllegalArgumentException(
                    "Ledger transaction is unbalanced: entries sum to " + sum + ", must be 0");
        }
    }
}
