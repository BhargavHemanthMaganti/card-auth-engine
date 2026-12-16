package com.cardauth.engine.support;

import com.cardauth.engine.authorization.AuthorizationRequest;
import com.cardauth.engine.card.Card;
import com.cardauth.engine.card.CardControls;
import com.cardauth.engine.card.CardService;
import com.cardauth.engine.company.CompanyService;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base class for tests that need the real database.
 *
 * <p>One Postgres container is started for the whole test run and shared by
 * every test class (the "singleton container" pattern), so tests stay fast.
 * Flyway runs the real migrations against it on startup. Each test creates its
 * own companies and cards, so tests don't depend on each other.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class PostgresTestBase {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    protected CompanyService companyService;

    @Autowired
    protected CardService cardService;

    /** A new company with {@code cents} available. */
    protected UUID newCompany(long cents) {
        UUID id = companyService.create("Test Co " + UUID.randomUUID().toString().substring(0, 6)).id();
        if (cents > 0) {
            companyService.fund(id, cents);
        }
        return id;
    }

    protected Card newCard(UUID companyId, CardControls controls) {
        Card card = cardService.create(companyId, "Test Holder", null);
        return controls == null ? card : cardService.setControls(card.id(), controls);
    }

    protected static AuthorizationRequest swipe(UUID cardId, long cents, String mcc) {
        return new AuthorizationRequest("net_" + UUID.randomUUID(), cardId, cents, "USD",
                new AuthorizationRequest.Merchant("Test Merchant", mcc, "US"));
    }
}
