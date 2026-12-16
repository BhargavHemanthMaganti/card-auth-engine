package com.cardauth.engine.authorization;

import com.fasterxml.jackson.annotation.JsonValue;

/** Matches the {@code auth_status} enum in Postgres. */
public enum AuthStatus {
    /** Hold placed, waiting for the final charge. */
    APPROVED,
    DECLINED,
    /** Some of the hold has been charged, the rest is still held. */
    PARTIALLY_CAPTURED,
    /** Fully charged, nothing held. */
    CAPTURED,
    /** Merchant cancelled before charging. */
    REVERSED,
    /** Never charged; the hold dropped off after N days. */
    EXPIRED;

    @JsonValue
    public String dbValue() {
        return name().toLowerCase();
    }

    public static AuthStatus fromDb(String value) {
        return valueOf(value.toUpperCase());
    }

    /** Can still be captured, reversed or expire. */
    public boolean isOpen() {
        return this == APPROVED || this == PARTIALLY_CAPTURED;
    }
}
