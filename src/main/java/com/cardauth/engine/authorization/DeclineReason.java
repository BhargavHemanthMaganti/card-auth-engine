package com.cardauth.engine.authorization;

import com.fasterxml.jackson.annotation.JsonValue;

/** Matches the {@code decline_reason} check constraint in Postgres. */
public enum DeclineReason {
    CARD_FROZEN,
    CARD_CLOSED,
    CURRENCY_NOT_SUPPORTED,
    MERCHANT_CATEGORY_BLOCKED,
    OVER_TRANSACTION_LIMIT,
    OVER_MONTHLY_LIMIT,
    INSUFFICIENT_FUNDS,
    /** Declined by the card network's backup rules while our engine was down. */
    STAND_IN_DECLINED;

    @JsonValue
    public String dbValue() {
        return name().toLowerCase();
    }

    public static DeclineReason fromDb(String value) {
        return value == null ? null : valueOf(value.toUpperCase());
    }
}
