package com.cardauth.engine.network;

import static org.assertj.core.api.Assertions.assertThat;

import com.cardauth.engine.authorization.AuthorizationRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StandInRulesTest {

    static AuthorizationRequest swipe(long cents, String mcc, String currency) {
        return new AuthorizationRequest("net_" + UUID.randomUUID(), UUID.randomUUID(), cents, currency,
                new AuthorizationRequest.Merchant("Somewhere", mcc, "US"));
    }

    @Test
    void approvesUpToTheLimit() {
        assertThat(StandInRules.decide(swipe(15_000, "5812", "USD")).approved()).isTrue();
        assertThat(StandInRules.decide(swipe(15_001, "5812", "USD")).approved()).isFalse();
    }

    @Test
    void neverApprovesGambling() {
        StandInRules.StandInDecision d = StandInRules.decide(swipe(100, "7995", "USD"));

        assertThat(d.approved()).isFalse();
        assertThat(d.reason()).contains("Gambling");
    }

    @Test
    void onlyUsd() {
        assertThat(StandInRules.decide(swipe(100, "5812", "EUR")).approved()).isFalse();
    }

    @Test
    void cantSeeCardRulesOrBalances() {
        // A $140 bar tab is fine by the network, whatever the card's own rules say.
        // That blind spot is what the catch-up report is for.
        assertThat(StandInRules.decide(swipe(14_000, "5813", "USD")).approved()).isTrue();
    }
}
