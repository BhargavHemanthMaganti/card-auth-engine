package com.cardauth.engine.authorization;

import com.cardauth.engine.card.CardControls;
import com.cardauth.engine.card.CardStatus;
import com.cardauth.engine.money.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Decides approve or decline. Pure logic: no database, no clock, so every rule is easy to test.
 *
 * <p>Rules run cheapest first and stop at the first failure. Every rule that ran is
 * recorded, which powers the dashboard's "why was this declined?" view.
 *
 * <p>The two expensive inputs are suppliers, so they're only fetched if they're needed:
 * this month's spend (a query) and the available balance (a row lock). A swipe that
 * fails an earlier rule never locks the company's account.
 */
public final class AuthorizationRules {

    private AuthorizationRules() {
    }

    public record Swipe(long amountMinor, String currency, String mcc) {
    }

    public record CardState(CardStatus status, CardControls controls) {
    }

    /** One rule that was checked. {@code detail} explains the outcome in plain words. */
    public record RuleCheck(String rule, boolean passed, String detail) {
    }

    public record Decision(boolean approved, DeclineReason declineReason, List<RuleCheck> checks) {

        public Decision {
            checks = List.copyOf(checks);
        }
    }

    public static Decision evaluate(CardState card,
                                    Swipe swipe,
                                    Predicate<String> currencySupported,
                                    LongSupplier spentThisMonth,
                                    LongSupplier availableBalance) {
        List<RuleCheck> checks = new ArrayList<>();
        CardControls controls = card.controls() == null ? CardControls.NONE : card.controls();
        Money amount = Money.of(swipe.amountMinor(), currencyOrUsd(swipe.currency()));

        // 1. Card must be usable
        if (card.status() == CardStatus.FROZEN) {
            return decline(checks, "card_active", DeclineReason.CARD_FROZEN, "Card is frozen");
        }
        if (card.status() == CardStatus.CLOSED) {
            return decline(checks, "card_active", DeclineReason.CARD_CLOSED, "Card is closed");
        }
        checks.add(pass("card_active", "Card is active"));

        // 2. Currency
        if (!currencySupported.test(swipe.currency())) {
            return decline(checks, "currency_supported", DeclineReason.CURRENCY_NOT_SUPPORTED,
                    swipe.currency() + " is not supported");
        }
        checks.add(pass("currency_supported", swipe.currency() + " is supported"));

        // 3. Blocked merchant categories
        if (controls.blockedMccs() != null) {
            if (controls.blockedMccs().contains(swipe.mcc())) {
                return decline(checks, "category_not_blocked", DeclineReason.MERCHANT_CATEGORY_BLOCKED,
                        "Merchant category " + swipe.mcc() + " is blocked on this card");
            }
            checks.add(pass("category_not_blocked", "Merchant category " + swipe.mcc() + " is not blocked"));
        }

        // 4. Allowed merchant categories
        if (controls.allowedMccs() != null) {
            if (!controls.allowedMccs().contains(swipe.mcc())) {
                return decline(checks, "category_allowed", DeclineReason.MERCHANT_CATEGORY_BLOCKED,
                        "Merchant category " + swipe.mcc() + " is not in this card's allowed list");
            }
            checks.add(pass("category_allowed", "Merchant category " + swipe.mcc() + " is allowed"));
        }

        // 5. Per-purchase limit
        if (controls.perTxnLimitMinor() != null) {
            Money limit = Money.of(controls.perTxnLimitMinor(), amount.currency().getCurrencyCode());
            if (amount.isGreaterThan(limit)) {
                return decline(checks, "per_purchase_limit", DeclineReason.OVER_TRANSACTION_LIMIT,
                        amount + " is over the " + limit + " per-purchase limit");
            }
            checks.add(pass("per_purchase_limit", amount + " is within the " + limit + " per-purchase limit"));
        }

        // 6. Monthly limit (only now do we query this month's spend)
        if (controls.monthlyLimitMinor() != null) {
            String currency = amount.currency().getCurrencyCode();
            Money limit = Money.of(controls.monthlyLimitMinor(), currency);
            Money spent = Money.of(spentThisMonth.getAsLong(), currency);
            Money after = spent.plus(amount);
            if (after.isGreaterThan(limit)) {
                return decline(checks, "monthly_limit", DeclineReason.OVER_MONTHLY_LIMIT,
                        "Spent " + spent + " this month; " + amount + " more would pass the " + limit + " limit");
            }
            checks.add(pass("monthly_limit", "Spent " + after + " of " + limit + " this month after this purchase"));
        }

        // 7. Money in the company's account (only now do we lock it)
        Money available = Money.of(availableBalance.getAsLong(), amount.currency().getCurrencyCode());
        if (amount.isGreaterThan(available)) {
            return decline(checks, "sufficient_funds", DeclineReason.INSUFFICIENT_FUNDS,
                    "Company has " + available + " available, needs " + amount);
        }
        checks.add(pass("sufficient_funds", "Company has " + available + " available"));

        return new Decision(true, null, checks);
    }

    private static RuleCheck pass(String rule, String detail) {
        return new RuleCheck(rule, true, detail);
    }

    private static Decision decline(List<RuleCheck> checks, String rule, DeclineReason reason, String detail) {
        checks.add(new RuleCheck(rule, false, detail));
        return new Decision(false, reason, checks);
    }

    /** Lets an unknown currency still produce a readable decline instead of a crash. */
    private static String currencyOrUsd(String currency) {
        try {
            java.util.Currency.getInstance(currency);
            return currency;
        } catch (IllegalArgumentException | NullPointerException e) {
            return "USD";
        }
    }
}
