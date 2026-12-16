package com.cardauth.engine.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cardauth.engine.authorization.ClearingService.ClearingResponse;
import com.cardauth.engine.error.ApiException;
import com.cardauth.engine.ledger.Balances;
import com.cardauth.engine.ledger.LedgerService;
import com.cardauth.engine.support.PostgresTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Final charges, cancellations, refunds and hold expiry. */
class ClearingTest extends PostgresTestBase {

    @Autowired
    AuthorizationService authorizations;

    @Autowired
    ClearingService clearing;

    @Autowired
    HoldExpiryJob expiryJob;

    @Autowired
    LedgerService ledger;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MockMvc mvc;

    UUID company;
    UUID cardId;

    @BeforeEach
    void companyWith100Dollars() {
        company = newCompany(10_000);
        cardId = newCard(company, null).id();
    }

    UUID approve(long cents) {
        AuthorizationResponse r = authorizations.authorize(swipe(cardId, cents, "5812"));
        assertThat(r.approved()).isTrue();
        return r.authorizationId();
    }

    Balances balance() {
        return companyService.balance(company);
    }

    @Test
    void captureWithTipChargesTheExtraFromAvailable() {
        UUID auth = approve(5_000); // dinner approved at $50

        ClearingResponse r = clearing.capture(auth, "cap_" + UUID.randomUUID(), 6_000, true); // $60 with tip

        assertThat(r.status()).isEqualTo(AuthStatus.CAPTURED);
        assertThat(r.capturedMinor()).isEqualTo(6_000);
        assertThat(balance()).isEqualTo(new Balances(4_000, 0, "USD"));
    }

    @Test
    void smallerFinalChargeReleasesTheRest() {
        UUID auth = approve(5_000);

        clearing.capture(auth, "cap_" + UUID.randomUUID(), 3_000, true);

        assertThat(balance()).isEqualTo(new Balances(7_000, 0, "USD"));
    }

    @Test
    void partialCapturesThenFinal() {
        UUID auth = approve(6_000); // an order shipped in two boxes

        ClearingResponse first = clearing.capture(auth, "cap_a_" + UUID.randomUUID(), 2_000, false);
        assertThat(first.status()).isEqualTo(AuthStatus.PARTIALLY_CAPTURED);
        assertThat(first.heldMinor()).isEqualTo(4_000);
        assertThat(balance()).isEqualTo(new Balances(4_000, 4_000, "USD"));

        ClearingResponse last = clearing.capture(auth, "cap_b_" + UUID.randomUUID(), 3_500, true);
        assertThat(last.status()).isEqualTo(AuthStatus.CAPTURED);
        assertThat(last.capturedMinor()).isEqualTo(5_500);
        assertThat(balance()).isEqualTo(new Balances(4_500, 0, "USD"));
    }

    @Test
    void captureOver120PercentIsRejected() {
        UUID auth = approve(5_000);

        assertThatThrownBy(() -> clearing.capture(auth, "cap_" + UUID.randomUUID(), 6_001, true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("120%");

        assertThat(balance()).isEqualTo(new Balances(5_000, 5_000, "USD")); // hold untouched
    }

    @Test
    void sameCaptureIdTwiceChargesOnce() {
        UUID auth = approve(5_000);
        String captureId = "cap_" + UUID.randomUUID();

        ClearingResponse first = clearing.capture(auth, captureId, 5_000, true);
        ClearingResponse again = clearing.capture(auth, captureId, 5_000, true);

        assertThat(again).isEqualTo(first);
        assertThat(balance()).isEqualTo(new Balances(5_000, 0, "USD"));
    }

    @Test
    void reversalReleasesTheHoldAndIsSafeToRepeat() {
        UUID auth = approve(5_000);

        assertThat(clearing.reverse(auth).status()).isEqualTo(AuthStatus.REVERSED);
        assertThat(clearing.reverse(auth).status()).isEqualTo(AuthStatus.REVERSED);

        assertThat(balance()).isEqualTo(new Balances(10_000, 0, "USD"));
        assertThatThrownBy(() -> clearing.capture(auth, "cap_" + UUID.randomUUID(), 100, true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("reversed");
    }

    @Test
    void declinedSwipeCantBeReversedOrCaptured() {
        AuthorizationResponse declined = authorizations.authorize(swipe(cardId, 50_000, "5812"));
        assertThat(declined.approved()).isFalse();

        assertThatThrownBy(() -> clearing.reverse(declined.authorizationId())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> clearing.capture(declined.authorizationId(), "cap_" + UUID.randomUUID(), 100, true))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void refundsGiveMoneyBackUpToWhatWasCaptured() {
        UUID auth = approve(5_000);
        clearing.capture(auth, "cap_" + UUID.randomUUID(), 5_000, true);

        clearing.refund(auth, "ref_" + UUID.randomUUID(), 2_000);
        assertThat(balance()).isEqualTo(new Balances(7_000, 0, "USD"));

        assertThatThrownBy(() -> clearing.refund(auth, "ref_" + UUID.randomUUID(), 3_001))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("refundable");

        ClearingResponse rest = clearing.refund(auth, "ref_" + UUID.randomUUID(), 3_000);
        assertThat(rest.refundedMinor()).isEqualTo(5_000);
        assertThat(balance()).isEqualTo(new Balances(10_000, 0, "USD"));
    }

    @Test
    void expiredHoldsAreReleasedByTheJob() {
        UUID open = approve(2_000);
        UUID partly = approve(3_000);
        clearing.capture(partly, "cap_" + UUID.randomUUID(), 1_000, false);
        jdbc.update("UPDATE authorizations SET expires_at = now() - interval '1 minute' WHERE id IN (?, ?)", open, partly);

        expiryJob.releaseExpiredHolds();

        assertThat(statusOf(open)).isEqualTo("expired");
        assertThat(statusOf(partly)).isEqualTo("captured"); // the charged part stays charged
        assertThat(balance()).isEqualTo(new Balances(9_000, 0, "USD"));
    }

    @Test
    void captureEndpointWorksOverHttp() throws Exception {
        UUID auth = approve(4_000);

        mvc.perform(post("/network/authorizations/{id}/captures", auth).contentType(APPLICATION_JSON)
                        .content("{\"network_capture_id\": \"cap_http_" + UUID.randomUUID()
                                + "\", \"amount_minor\": 4500, \"is_final\": true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("captured"))
                .andExpect(jsonPath("$.captured_minor").value(4500));

        mvc.perform(post("/network/authorizations/{id}/captures", auth).contentType(APPLICATION_JSON)
                        .content("{\"network_capture_id\": \"cap_x\", \"amount_minor\": 100}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("authorization_not_capturable"));
    }

    @Test
    void theBooksStillBalance() {
        UUID a = approve(1_000);
        clearing.capture(a, "cap_" + UUID.randomUUID(), 1_200, true);
        clearing.refund(a, "ref_" + UUID.randomUUID(), 200);
        clearing.reverse(approve(500));

        assertThat(ledger.health().healthy()).isTrue();
    }

    private String statusOf(UUID id) {
        return jdbc.queryForObject("SELECT status::text FROM authorizations WHERE id = ?", String.class, id);
    }
}
