package com.cardauth.engine.authorization;

import com.fasterxml.jackson.annotation.JsonValue;

/** Who decided a swipe. Matches the {@code decided_by} check constraint in Postgres. */
public enum DecidedBy {
    /** Our engine. */
    ISSUER,
    /** The card network's backup rules, while our engine was down. */
    NETWORK_STAND_IN;

    @JsonValue
    public String dbValue() {
        return name().toLowerCase();
    }

    public static DecidedBy fromDb(String value) {
        return value == null ? null : valueOf(value.toUpperCase());
    }
}
