package com.cardauth.engine.company;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cardauth.engine.support.PostgresTestBase;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** The HTTP API, exactly as a client would call it. */
class CompanyApiTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void createCompanyReturnsItsId() throws Exception {
        mvc.perform(post("/companies").contentType(APPLICATION_JSON)
                        .content("{\"name\": \"Acme Robotics\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Acme Robotics"))
                .andExpect(jsonPath("$.created_at").isNotEmpty());
    }

    @Test
    void newCompanyStartsAtZero() throws Exception {
        String id = createCompany("Fresh Co");

        mvc.perform(get("/companies/{id}/balance", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available_minor").value(0))
                .andExpect(jsonPath("$.held_minor").value(0))
                .andExpect(jsonPath("$.currency").value("USD"));
    }

    @Test
    void fundingAddsUp() throws Exception {
        String id = createCompany("Funded Co");

        fund(id, "{\"amount_minor\": 500000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available_minor").value(500000));
        fund(id, "{\"amount_minor\": 1250}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available_minor").value(501250))
                .andExpect(jsonPath("$.held_minor").value(0));

        mvc.perform(get("/companies/{id}/balance", id))
                .andExpect(jsonPath("$.available_minor").value(501250));
    }

    @Test
    void rejectsZeroNegativeOrMissingAmounts() throws Exception {
        String id = createCompany("Strict Co");

        for (String body : new String[] {"{\"amount_minor\": 0}", "{\"amount_minor\": -500}", "{}"}) {
            fund(id, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("invalid_request"));
        }
        fund(id, "not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_request"));
    }

    @Test
    void rejectsAbsurdlyLargeTopUps() throws Exception {
        String id = createCompany("Typo Co");

        fund(id, "{\"amount_minor\": 1000000001}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsBlankName() throws Exception {
        mvc.perform(post("/companies").contentType(APPLICATION_JSON).content("{\"name\": \"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_request"));
    }

    @Test
    void unknownCompanyIs404() throws Exception {
        String unknown = UUID.randomUUID().toString();

        mvc.perform(get("/companies/{id}/balance", unknown))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("company_not_found"));
        fund(unknown, "{\"amount_minor\": 100}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("company_not_found"));
    }

    @Test
    void malformedIdIs400() throws Exception {
        mvc.perform(get("/companies/{id}/balance", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownUrlIs404NotA500() throws Exception {
        mvc.perform(get("/does-not-exist"))
                .andExpect(status().isNotFound());
    }

    // ---- helpers ------------------------------------------------------

    private String createCompany(String name) throws Exception {
        String json = mvc.perform(post("/companies").contentType(APPLICATION_JSON)
                        .content("{\"name\": \"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private org.springframework.test.web.servlet.ResultActions fund(String id, String body) throws Exception {
        return mvc.perform(post("/companies/{id}/fund", id).contentType(APPLICATION_JSON).content(body));
    }
}
