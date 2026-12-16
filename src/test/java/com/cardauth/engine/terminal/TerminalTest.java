package com.cardauth.engine.terminal;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cardauth.engine.network.CardNetworkGateway;
import com.cardauth.engine.support.PostgresTestBase;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The phone-as-card-terminal API. */
class TerminalTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    CardNetworkGateway network;

    @AfterEach
    void engineBackOnline() {
        network.bringEngineBack();
    }

    @Test
    void listsCardsForThePhonePicker() throws Exception {
        mvc.perform(get("/terminal/cards"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.last4 == '4242')].company_name")
                        .value(org.hamcrest.Matchers.hasItem("Acme Robotics")));
    }

    @Test
    void phonePaymentIsDecidedByTheEngine() throws Exception {
        UUID card = newCard(newCompany(10_000), null).id();

        tap(card, 450, "Blue Bottle Coffee", "5812")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approved").value(true))
                .andExpect(jsonPath("$.decided_by").value("issuer"))
                .andExpect(jsonPath("$.authorization_id").isNotEmpty())
                .andExpect(jsonPath("$.available_after_minor").value(9_550));
    }

    @Test
    void phonePaymentDuringAnOutageIsDecidedByTheNetwork() throws Exception {
        UUID card = newCard(newCompany(10_000), null).id();
        network.takeEngineDown();

        tap(card, 1_200, "The Rusty Nail Bar", "5813")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approved").value(true))
                .andExpect(jsonPath("$.decided_by").value("network_stand_in"))
                .andExpect(jsonPath("$.authorization_id").doesNotExist());
        tap(card, 5_000, "Lucky Spins Casino", "7995")
                .andExpect(jsonPath("$.approved").value(false))
                .andExpect(jsonPath("$.decline_reason").value("stand_in_declined"))
                .andExpect(jsonPath("$.stand_in_reason").value(org.hamcrest.Matchers.containsString("Gambling")));
    }

    @Test
    void invalidPaymentsAre400() throws Exception {
        UUID card = newCard(newCompany(10_000), null).id();

        tap(card, 0, "Cafe", "5812").andExpect(status().isBadRequest());
        tap(card, 100_001, "Cafe", "5812").andExpect(status().isBadRequest());
        tap(card, 100, "Cafe", "cafe").andExpect(status().isBadRequest());
        tap(card, 100, " ", "5812").andExpect(status().isBadRequest());
    }

    @Test
    void unknownCardIs404() throws Exception {
        tap(UUID.randomUUID(), 100, "Cafe", "5812").andExpect(status().isNotFound());
    }

    @Test
    void tellsTheDashboardWhereToPointTheQrCode() throws Exception {
        mvc.perform(get("/terminal/address"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.addresses").isArray());
    }

    private ResultActions tap(UUID card, long cents, String merchant, String mcc) throws Exception {
        return mvc.perform(post("/terminal/payments").contentType(APPLICATION_JSON).content("""
                {"card_id": "%s", "amount_minor": %d, "merchant": {"name": "%s", "mcc": "%s"}}
                """.formatted(card, cents, merchant, mcc)));
    }
}
