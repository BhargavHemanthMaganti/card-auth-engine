package com.cardauth.engine.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cardauth.engine.support.PostgresTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** A client retrying a top-up (e.g. after a timeout) must not add the money twice. */
class FundingIdempotencyTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void sameKeyTwiceMovesMoneyOnce() throws Exception {
        UUID company = newCompany(0);
        String key = UUID.randomUUID().toString();

        String first = fund(company, key, 50_000).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String retry = fund(company, key, 50_000).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(retry).isEqualTo(first);
        assertThat(companyService.balance(company).availableMinor()).isEqualTo(50_000);
    }

    @Test
    void sameKeyWithADifferentAmountIsRejected() throws Exception {
        UUID company = newCompany(0);
        String key = UUID.randomUUID().toString();
        fund(company, key, 50_000).andExpect(status().isOk());

        fund(company, key, 99_000)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("idempotency_key_reused"));
        assertThat(companyService.balance(company).availableMinor()).isEqualTo(50_000);
    }

    @Test
    void differentKeysAreDifferentTopUps() throws Exception {
        UUID company = newCompany(0);

        fund(company, UUID.randomUUID().toString(), 1_000).andExpect(status().isOk());
        fund(company, UUID.randomUUID().toString(), 1_000).andExpect(status().isOk());

        assertThat(companyService.balance(company).availableMinor()).isEqualTo(2_000);
    }

    @Test
    void failedRequestDoesNotBurnTheKey() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID unknown = UUID.randomUUID();
        fund(unknown, key, 1_000).andExpect(status().isNotFound());

        // Nothing was saved for the failed attempt, so the key can be used again
        UUID company = newCompany(0);
        fund(company, key, 1_000).andExpect(status().isOk());
    }

    @Test
    void companiesAreListedWithBalances() throws Exception {
        UUID company = newCompany(12_345);

        mvc.perform(get("/companies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + company + "')].available_minor").value(org.hamcrest.Matchers.contains(12_345)));
    }

    private ResultActions fund(UUID company, String key, long cents) throws Exception {
        return mvc.perform(post("/companies/{id}/fund", company)
                .contentType(APPLICATION_JSON)
                .header("Idempotency-Key", key)
                .content("{\"amount_minor\": " + cents + "}"));
    }
}
