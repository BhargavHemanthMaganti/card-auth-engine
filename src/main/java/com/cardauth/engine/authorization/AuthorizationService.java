package com.cardauth.engine.authorization;

import com.cardauth.engine.authorization.AuthorizationRepository.LockedCard;
import com.cardauth.engine.authorization.AuthorizationRepository.NewAuthorization;
import com.cardauth.engine.authorization.AuthorizationRules.CardState;
import com.cardauth.engine.authorization.AuthorizationRules.Decision;
import com.cardauth.engine.authorization.AuthorizationRules.Swipe;
import com.cardauth.engine.config.AppProperties;
import com.cardauth.engine.error.NotFoundException;
import com.cardauth.engine.events.LiveEvents;
import com.cardauth.engine.events.SwipeEvent;
import com.cardauth.engine.ledger.CompanyAccounts;
import com.cardauth.engine.ledger.LedgerService;
import com.cardauth.engine.ledger.MoneyMovements;
import com.cardauth.engine.money.Money;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The hot path: decides approve or decline for a swipe. See docs/authorize-flow.md.
 *
 * <p>Lock order, always: card, then the company's available account. That order is
 * what makes simultaneous swipes safe without deadlocks.
 */
@Service
public class AuthorizationService {

    private final AuthorizationRepository authorizations;
    private final LedgerService ledger;
    private final TransactionTemplate tx;
    private final AppProperties properties;
    private final LiveEvents events;
    private final ObjectMapper json;

    public AuthorizationService(AuthorizationRepository authorizations, LedgerService ledger,
                                TransactionTemplate tx, AppProperties properties,
                                LiveEvents events, ObjectMapper json) {
        this.authorizations = authorizations;
        this.ledger = ledger;
        this.tx = tx;
        this.properties = properties;
        this.events = events;
        this.json = json;
    }

    private record Outcome(AuthorizationResponse response, boolean duplicate, LockedCard card) {
    }

    public AuthorizationResponse authorize(AuthorizationRequest request) {
        long startNanos = System.nanoTime();

        // Fast path for a duplicate swipe: no locks needed, same answer as before
        Optional<AuthorizationResponse> existing = authorizations.findResponse(request.networkAuthId());
        if (existing.isPresent()) {
            publishDuplicate(request, existing.get());
            return existing.get();
        }

        Outcome outcome;
        try {
            outcome = tx.execute(status -> decide(request, startNanos));
        } catch (DuplicateKeyException race) {
            // The same network_auth_id was decided by another request at the same moment.
            // Our transaction rolled back (including any hold); return the winner's answer.
            AuthorizationResponse winner = authorizations.findResponse(request.networkAuthId()).orElseThrow(() -> race);
            publishDuplicate(request, winner);
            return winner;
        }

        // Only after commit: tell the dashboards
        if (outcome.duplicate()) {
            publishDuplicate(request, outcome.response());
        } else {
            publishDecision(request, outcome.card(), outcome.response());
        }
        return outcome.response();
    }

    private Outcome decide(AuthorizationRequest request, long startNanos) {
        // Lock 1: the card. Serializes swipes on this card (monthly limit can't be raced).
        LockedCard card = authorizations.lockCard(request.cardId())
                .orElseThrow(() -> new NotFoundException("card", request.cardId()));

        // Re-check after the lock: this swipe's twin may have just finished
        Optional<AuthorizationResponse> twin = authorizations.findResponse(request.networkAuthId());
        if (twin.isPresent()) {
            return new Outcome(twin.get(), true, card);
        }

        Decision decision = AuthorizationRules.evaluate(
                new CardState(card.status(), card.controls()),
                new Swipe(request.amountMinor(), request.currency(), request.merchant().mcc()),
                currency -> properties.supportsCurrency(currency) && currency.equals(card.companyCurrency()),
                () -> authorizations.spentThisMonth(card.id()),
                // Lock 2: the company's money. Only taken if every earlier rule passed.
                () -> ledger.lockAvailableBalance(card.companyId()));

        UUID authorizationId = UUID.randomUUID();
        long held = 0;
        if (decision.approved()) {
            CompanyAccounts accounts = ledger.companyAccounts(card.companyId()).orElseThrow();
            ledger.post(MoneyMovements.hold(accounts, Money.of(request.amountMinor(), request.currency()), authorizationId));
            held = request.amountMinor();
        }

        long availableAfter = ledger.availableBalance(card.companyId());
        BigDecimal decisionMs = millisSince(startNanos);
        AuthorizationResponse response = new AuthorizationResponse(
                authorizationId, decision.approved(), decision.declineReason(), availableAfter, decisionMs);

        authorizations.insert(new NewAuthorization(
                authorizationId, request, decision.approved(), decision.declineReason(), held,
                toJson(decision), decisionMs, availableAfter, properties.holdExpiryDays()));

        return new Outcome(response, false, card);
    }

    private void publishDecision(AuthorizationRequest request, LockedCard card, AuthorizationResponse response) {
        events.publish("authorization", new SwipeEvent(
                "authorization", response.authorizationId(), request.networkAuthId(),
                card.id(), card.last4(), card.cardholderName(), card.companyId(),
                request.merchant().name(), request.merchant().mcc(), request.amountMinor(), request.currency(),
                response.approved(), response.declineReason(),
                response.approved() ? AuthStatus.APPROVED : AuthStatus.DECLINED,
                response.decisionMs(), response.availableAfterMinor(), OffsetDateTime.now()));
    }

    private void publishDuplicate(AuthorizationRequest request, AuthorizationResponse original) {
        events.publish("duplicate", new SwipeEvent(
                "duplicate", original.authorizationId(), request.networkAuthId(),
                request.cardId(), null, null, null,
                request.merchant().name(), request.merchant().mcc(), request.amountMinor(), request.currency(),
                original.approved(), original.declineReason(), null,
                original.decisionMs(), original.availableAfterMinor(), OffsetDateTime.now()));
    }

    private String toJson(Decision decision) {
        try {
            return json.writeValueAsString(decision.checks());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static BigDecimal millisSince(long startNanos) {
        return BigDecimal.valueOf(System.nanoTime() - startNanos)
                .movePointLeft(6)
                .setScale(3, RoundingMode.HALF_UP);
    }
}
