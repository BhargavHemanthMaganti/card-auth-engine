package com.cardauth.engine.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cardauth.engine.simulator.CardNetworkSimulator.DoubleSwipeResult;
import com.cardauth.engine.simulator.CardNetworkSimulator.StressResult;
import com.cardauth.engine.support.PostgresTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** The fake card network and the demo buttons the dashboard uses. */
class SimulatorTest extends PostgresTestBase {

    @Autowired
    CardNetworkSimulator simulator;

    @Autowired
    MockMvc mvc;

    @Test
    void demoDataIsLoadedOnStartup() throws Exception {
        mvc.perform(get("/companies/{id}/cards", "c0000000-0000-0000-0000-000000000001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void swipeReturnsTheRequestAndTheDecision() throws Exception {
        UUID card = newCard(newCompany(1_000_000), null).id();

        mvc.perform(post("/simulator/swipes").contentType(APPLICATION_JSON).content("{\"card_id\": \"" + card + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.card_id").value(card.toString()))
                .andExpect(jsonPath("$.request.merchant.mcc").isNotEmpty())
                .andExpect(jsonPath("$.response.approved").isBoolean());
    }

    @Test
    void doubleSwipeCreatesOneAuthorization() {
        UUID card = newCard(newCompany(1_000_000), null).id();

        DoubleSwipeResult result = simulator.doubleSwipe(card);

        assertThat(result.sameAnswer()).isTrue();
        assertThat(result.authorizationsCreated()).isEqualTo(1);
    }

    @Test
    void stressTestKeepsTheBooksRight() {
        StressResult result = simulator.stress(300, 16);

        assertThat(result.sent()).isEqualTo(300);
        assertThat(result.errors()).isZero();
        assertThat(result.approved() + result.declined()).isEqualTo(300);
        assertThat(result.duplicatesAllGotSameAnswer()).isTrue();
        assertThat(result.authorizationsCreated()).isEqualTo(result.uniqueSwipes());
        assertThat(result.ledger().healthy()).isTrue();
        assertThat(result.p99Ms()).isPositive();
    }

    @Test
    void autoTrafficCanBeSwitchedOnAndOff() throws Exception {
        mvc.perform(put("/simulator/auto").contentType(APPLICATION_JSON).content("{\"enabled\": true}"))
                .andExpect(jsonPath("$.enabled").value(true));
        mvc.perform(put("/simulator/auto").contentType(APPLICATION_JSON).content("{\"enabled\": false}"))
                .andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(get("/simulator/auto")).andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void ledgerHealthEndpoint() throws Exception {
        mvc.perform(get("/ledger/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.healthy").value(true))
                .andExpect(jsonPath("$.balanced").value(true));
    }
}
