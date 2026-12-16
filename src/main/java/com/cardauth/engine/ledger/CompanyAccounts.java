package com.cardauth.engine.ledger;

import java.util.Objects;
import java.util.UUID;

/** The two ledger accounts every company has. */
public record CompanyAccounts(UUID companyId, UUID available, UUID held, String currency) {

    public CompanyAccounts {
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(available, "available");
        Objects.requireNonNull(held, "held");
        Objects.requireNonNull(currency, "currency");
    }
}
