package com.cardauth.engine.ledger;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LedgerController {

    private final LedgerService ledger;

    public LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    /** Totals per kind of account, for the money-flow map. */
    @GetMapping("/ledger/accounts")
    public LedgerSummary accounts() {
        return ledger.summary();
    }

    /** Are the books right? Shown on the dashboard after a stress test. */
    @GetMapping("/ledger/health")
    public LedgerHealth health() {
        return ledger.health();
    }
}
