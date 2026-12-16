package com.cardauth.engine.card;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Spending rules for one card. {@code null} means "no rule of this type".
 *
 * @param perTxnLimitMinor  max for a single purchase, in cents
 * @param monthlyLimitMinor max per calendar month (UTC), in cents
 * @param allowedMccs       if set, ONLY these merchant categories are allowed
 * @param blockedMccs       these merchant categories are always declined
 */
public record CardControls(
        Long perTxnLimitMinor,
        Long monthlyLimitMinor,
        List<String> allowedMccs,
        List<String> blockedMccs) {

    private static final Pattern MCC = Pattern.compile("\\d{4}");

    public static final CardControls NONE = new CardControls(null, null, null, null);

    public CardControls {
        requirePositive(perTxnLimitMinor, "per_txn_limit_minor");
        requirePositive(monthlyLimitMinor, "monthly_limit_minor");
        allowedMccs = cleanMccs(allowedMccs, "allowed_mccs");
        blockedMccs = cleanMccs(blockedMccs, "blocked_mccs");
    }

    private static void requirePositive(Long value, String field) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static List<String> cleanMccs(List<String> mccs, String field) {
        if (mccs == null || mccs.isEmpty()) {
            return null; // an empty list means "no rule", same as null
        }
        for (String mcc : mccs) {
            if (mcc == null || !MCC.matcher(mcc).matches()) {
                throw new IllegalArgumentException(field + " must contain 4-digit merchant category codes, got: " + mcc);
            }
        }
        return List.copyOf(mccs);
    }
}
