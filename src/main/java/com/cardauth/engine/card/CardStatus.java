package com.cardauth.engine.card;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** Matches the {@code card_status} enum in Postgres. In JSON: "active", "frozen", "closed". */
public enum CardStatus {
    ACTIVE, FROZEN, CLOSED;

    @JsonValue
    public String dbValue() {
        return name().toLowerCase();
    }

    @JsonCreator
    public static CardStatus fromDb(String value) {
        for (CardStatus status : values()) {
            if (status.dbValue().equalsIgnoreCase(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("status must be one of: active, frozen, closed");
    }
}
