package com.cardauth.engine.ledger;

/** Matches the {@code ledger_transactions.kind} check constraint in Postgres. */
public enum TransactionKind {
    FUNDING("funding"),
    AUTH_HOLD("auth_hold"),
    HOLD_RELEASE("hold_release"),
    CAPTURE("capture"),
    REFUND("refund");

    private final String dbValue;

    TransactionKind(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }
}
