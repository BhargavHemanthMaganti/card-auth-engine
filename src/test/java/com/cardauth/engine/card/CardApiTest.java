package com.cardauth.engine.card;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cardauth.engine.support.PostgresTestBase;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

class CardApiTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void createAndReadACard() throws Exception {
        UUID company = newCompany(0);

        String json = createCard(company, "Maya Chen", "4242")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cardholder_name").value("Maya Chen"))
                .andExpect(jsonPath("$.last4").value("4242"))
                .andExpect(jsonPath("$.status").value("active"))
                .andExpect(jsonPath("$.spent_this_month_minor").value(0))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(json, "$.id");

        mvc.perform(get("/cards/{id}", id)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(get("/companies/{id}/cards", company))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void last4IsGeneratedIfMissing() throws Exception {
        mvc.perform(post("/cards").contentType(APPLICATION_JSON)
                        .content("{\"company_id\": \"" + newCompany(0) + "\", \"cardholder_name\": \"Leo\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.last4").value(org.hamcrest.Matchers.matchesPattern("\\d{4}")));
    }

    @Test
    void freezeUnfreezeAndClose() throws Exception {
        String id = idOf(createCard(newCompany(0), "Sam", "5150"));

        setStatus(id, "frozen").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("frozen"));
        setStatus(id, "active").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("active"));
        setStatus(id, "closed").andExpect(status().isOk());
        setStatus(id, "active")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("card_closed"));
        setStatus(id, "melted").andExpect(status().isBadRequest());
    }

    @Test
    void setAndClearSpendingRules() throws Exception {
        String id = idOf(createCard(newCompany(0), "Maya", "4242"));

        mvc.perform(put("/cards/{id}/controls", id).contentType(APPLICATION_JSON).content("""
                        {"per_txn_limit_minor": 20000, "monthly_limit_minor": 50000,
                         "allowed_mccs": ["5734", "5817"], "blocked_mccs": null}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controls.per_txn_limit_minor").value(20000))
                .andExpect(jsonPath("$.controls.allowed_mccs[1]").value("5817"))
                .andExpect(jsonPath("$.controls.blocked_mccs").doesNotExist());

        mvc.perform(put("/cards/{id}/controls", id).contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controls.per_txn_limit_minor").doesNotExist())
                .andExpect(jsonPath("$.controls.allowed_mccs").doesNotExist());
    }

    @Test
    void badRulesAre400() throws Exception {
        String id = idOf(createCard(newCompany(0), "Maya", "4242"));

        mvc.perform(put("/cards/{id}/controls", id).contentType(APPLICATION_JSON)
                        .content("{\"allowed_mccs\": [\"bars\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("allowed_mccs")));
        mvc.perform(put("/cards/{id}/controls", id).contentType(APPLICATION_JSON)
                        .content("{\"per_txn_limit_minor\": -5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownCompanyOrCardIs404() throws Exception {
        createCard(UUID.randomUUID(), "Ghost", "0000")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("company_not_found"));
        mvc.perform(get("/cards/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("card_not_found"));
    }

    @Test
    void invalidCardRequestsAre400() throws Exception {
        createCard(newCompany(0), " ", "4242").andExpect(status().isBadRequest());
        createCard(newCompany(0), "Maya", "42").andExpect(status().isBadRequest());
    }

    private ResultActions createCard(UUID companyId, String name, String last4) throws Exception {
        return mvc.perform(post("/cards").contentType(APPLICATION_JSON).content(
                "{\"company_id\": \"" + companyId + "\", \"cardholder_name\": \"" + name + "\", \"last4\": \"" + last4 + "\"}"));
    }

    private ResultActions setStatus(String id, String status) throws Exception {
        return mvc.perform(patch("/cards/{id}", id).contentType(APPLICATION_JSON)
                .content("{\"status\": \"" + status + "\"}"));
    }

    private static String idOf(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }
}
