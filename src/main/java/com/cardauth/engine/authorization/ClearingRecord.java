package com.cardauth.engine.authorization;

import java.util.UUID;

public record ClearingRecord(UUID id, UUID authorizationId, long amountMinor) {
}
