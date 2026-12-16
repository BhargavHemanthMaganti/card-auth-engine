package com.cardauth.engine.network;

import com.cardauth.engine.authorization.AuthorizationRequest;
import com.cardauth.engine.money.Money;
import java.util.Set;

/**
 * The card network's backup rules, used when our engine doesn't answer ("stand-in processing").
 *
 * <p>Real networks keep a small set of per-issuer parameters for this: a limit per purchase,
 * risky categories to refuse, and so on. They can't see the card's status, its monthly
 * spend or the company's balance. That's exactly why some stand-in approvals turn out to
 * be ones our engine would have declined, which the catch-up report shows.
 */
public final class StandInRules {

    /** Approve anything up to $150.00 ... */
    public static final long LIMIT_MINOR = 15_000;
    /** ... except gambling. */
    public static final Set<String> BLOCKED_MCCS = Set.of("7995");

    private StandInRules() {
    }

    public record StandInDecision(boolean approved, String reason) {
    }

    public static StandInDecision decide(AuthorizationRequest request) {
        if (!"USD".equals(request.currency())) {
            return new StandInDecision(false, "Only USD is approved in stand-in");
        }
        if (BLOCKED_MCCS.contains(request.merchant().mcc())) {
            return new StandInDecision(false, "Gambling is never approved in stand-in");
        }
        if (request.amountMinor() > LIMIT_MINOR) {
            return new StandInDecision(false, "Over the " + Money.usd(LIMIT_MINOR) + " stand-in limit");
        }
        return new StandInDecision(true, null);
    }
}
