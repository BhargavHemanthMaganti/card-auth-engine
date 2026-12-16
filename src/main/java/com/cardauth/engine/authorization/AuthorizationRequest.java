package com.cardauth.engine.authorization;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** What the card network sends when a card is swiped. See docs/api.md. */
public record AuthorizationRequest(
        @NotBlank @Size(max = 100) String networkAuthId,
        @NotNull UUID cardId,
        @Positive @Max(100_000_000L) long amountMinor,
        @NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be a 3-letter code like USD") String currency,
        @NotNull @Valid Merchant merchant) {

    public record Merchant(
            @NotBlank @Size(max = 200) String name,
            @NotNull @Pattern(regexp = "\\d{4}", message = "must be a 4-digit merchant category code") String mcc,
            @Pattern(regexp = "[A-Z]{2}", message = "must be a 2-letter country code") String country) {
    }
}
