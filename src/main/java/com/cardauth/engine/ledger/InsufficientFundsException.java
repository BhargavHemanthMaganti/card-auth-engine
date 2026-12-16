package com.cardauth.engine.ledger;

import com.cardauth.engine.error.ApiException;
import org.springframework.http.HttpStatus;

/** Raised when the database's no_overdraft rule refuses a ledger transaction. */
public class InsufficientFundsException extends ApiException {

    public InsufficientFundsException() {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "insufficient_funds",
                "Not enough available balance for this transaction");
    }
}
