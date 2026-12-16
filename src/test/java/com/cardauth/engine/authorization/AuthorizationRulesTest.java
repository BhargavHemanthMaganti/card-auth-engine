package com.cardauth.engine.authorization;

import static org.assertj.core.api.Assertions.assertThat;

import com.cardauth.engine.authorization.AuthorizationRules.CardState;
import com.cardauth.engine.authorization.AuthorizationRules.Decision;
import com.cardauth.engine.authorization.AuthorizationRules.RuleCheck;
import com.cardauth.engine.authorization.AuthorizationRules.Swipe;
import com.cardauth.engine.card.CardControls;
import com.cardauth.engine.card.CardStatus;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

class AuthorizationRulesTest {

    static final CardControls NO_RULES = CardControls.NONE;
    static final Swipe COFFEE = new Swipe(500, "USD", "5812");

    Decision run(CardStatus status, CardControls controls, Swipe swipe, long spent, long available) {
        return AuthorizationRules.evaluate(new CardState(status, controls), swipe,
                "USD"::equals, () -> spent, () -> available);
    }

    @Test
    void approvesWhenEverythingPasses() {
        Decision d = run(CardStatus.ACTIVE, NO_RULES, COFFEE, 0, 10_000);

        assertThat(d.approved()).isTrue();
        assertThat(d.declineReason()).isNull();
        assertThat(d.checks()).extracting(RuleCheck::rule)
                .containsExactly("card_active", "currency_supported", "sufficient_funds");
    }

    @Test
    void frozenAndClosedCardsAreDeclinedFirst() {
        assertThat(run(CardStatus.FROZEN, NO_RULES, COFFEE, 0, 10_000).declineReason())
                .isEqualTo(DeclineReason.CARD_FROZEN);
        assertThat(run(CardStatus.CLOSED, NO_RULES, COFFEE, 0, 10_000).declineReason())
                .isEqualTo(DeclineReason.CARD_CLOSED);
    }

    @Test
    void unsupportedCurrencyIsDeclined() {
        Decision d = run(CardStatus.ACTIVE, NO_RULES, new Swipe(500, "EUR", "5812"), 0, 10_000);

        assertThat(d.declineReason()).isEqualTo(DeclineReason.CURRENCY_NOT_SUPPORTED);
    }

    @Test
    void blockedCategoryIsDeclined() {
        CardControls noBars = new CardControls(null, null, null, List.of("5813"));

        Decision d = run(CardStatus.ACTIVE, noBars, new Swipe(500, "USD", "5813"), 0, 10_000);

        assertThat(d.declineReason()).isEqualTo(DeclineReason.MERCHANT_CATEGORY_BLOCKED);
        assertThat(d.checks()).last().extracting(RuleCheck::rule).isEqualTo("category_not_blocked");
    }

    @Test
    void categoryOutsideTheAllowedListIsDeclined() {
        CardControls softwareOnly = new CardControls(null, null, List.of("5734", "5817"), null);

        assertThat(run(CardStatus.ACTIVE, softwareOnly, COFFEE, 0, 10_000).declineReason())
                .isEqualTo(DeclineReason.MERCHANT_CATEGORY_BLOCKED);
        assertThat(run(CardStatus.ACTIVE, softwareOnly, new Swipe(500, "USD", "5817"), 0, 10_000).approved())
                .isTrue();
    }

    @Test
    void perPurchaseLimitIsInclusive() {
        CardControls max20 = new CardControls(2_000L, null, null, null);

        assertThat(run(CardStatus.ACTIVE, max20, new Swipe(2_000, "USD", "5812"), 0, 10_000).approved()).isTrue();
        assertThat(run(CardStatus.ACTIVE, max20, new Swipe(2_001, "USD", "5812"), 0, 10_000).declineReason())
                .isEqualTo(DeclineReason.OVER_TRANSACTION_LIMIT);
    }

    @Test
    void monthlyLimitCountsWhatWasAlreadySpent() {
        CardControls max500 = new CardControls(null, 50_000L, null, null);

        assertThat(run(CardStatus.ACTIVE, max500, new Swipe(1_000, "USD", "5812"), 49_000, 100_000).approved())
                .isTrue();
        Decision over = run(CardStatus.ACTIVE, max500, new Swipe(1_001, "USD", "5812"), 49_000, 100_000);
        assertThat(over.declineReason()).isEqualTo(DeclineReason.OVER_MONTHLY_LIMIT);
        assertThat(over.checks()).last().extracting(RuleCheck::detail).asString().contains("USD 490.00");
    }

    @Test
    void notEnoughMoneyIsInsufficientFunds() {
        Decision d = run(CardStatus.ACTIVE, NO_RULES, new Swipe(4_001, "USD", "5812"), 0, 4_000);

        assertThat(d.declineReason()).isEqualTo(DeclineReason.INSUFFICIENT_FUNDS);
        assertThat(run(CardStatus.ACTIVE, NO_RULES, new Swipe(4_000, "USD", "5812"), 0, 4_000).approved()).isTrue();
    }

    @Test
    void earlyDeclineNeverTouchesTheDatabaseInputs() {
        AtomicBoolean spentQueried = new AtomicBoolean();
        AtomicBoolean balanceLocked = new AtomicBoolean();
        LongSupplier spent = () -> {
            spentQueried.set(true);
            return 0;
        };
        LongSupplier available = () -> {
            balanceLocked.set(true);
            return 0;
        };

        AuthorizationRules.evaluate(new CardState(CardStatus.FROZEN, new CardControls(null, 1L, null, null)),
                COFFEE, "USD"::equals, spent, available);

        assertThat(spentQueried).isFalse();
        assertThat(balanceLocked).isFalse(); // a frozen card never locks the company's money
    }

    @Test
    void stopsAtTheFirstFailedRule() {
        CardControls strict = new CardControls(100L, 100L, List.of("5734"), List.of("5812"));

        Decision d = run(CardStatus.ACTIVE, strict, COFFEE, 0, 0);

        assertThat(d.declineReason()).isEqualTo(DeclineReason.MERCHANT_CATEGORY_BLOCKED);
        assertThat(d.checks()).hasSize(3); // card_active, currency_supported, category_not_blocked
        assertThat(d.checks()).filteredOn(c -> !c.passed()).hasSize(1);
    }
}
