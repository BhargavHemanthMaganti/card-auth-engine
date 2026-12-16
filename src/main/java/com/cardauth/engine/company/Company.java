package com.cardauth.engine.company;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Company(UUID id, String name, OffsetDateTime createdAt) {
}
