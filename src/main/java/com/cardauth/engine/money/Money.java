package com.cardauth.engine.money;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;

/**
 * An amount of money in the smallest unit of its currency (cents for USD).
 *
 * <p>Never use double or float for money: 0.1 + 0.2 != 0.3 in floating point.
 * Whole numbers of cents are exact, and overflow throws instead of wrapping.
 */
public record Money(long minorUnits, Currency currency) implements Comparable<Money> {

    public Money {
        Objects.requireNonNull(currency, "currency");
    }

    public static Money of(long minorUnits, String currencyCode) {
        return new Money(minorUnits, Currency.getInstance(currencyCode));
    }

    public static Money usd(long cents) {
        return of(cents, "USD");
    }

    public static Money zero(String currencyCode) {
        return of(0, currencyCode);
    }

    /**
     * Parses a decimal string like "12.34" into minor units.
     * Rejects amounts with more decimals than the currency allows (e.g. "1.234" USD).
     */
    public static Money parse(String amount, String currencyCode) {
        Currency currency = Currency.getInstance(currencyCode);
        int digits = currency.getDefaultFractionDigits();
        try {
            long minor = new BigDecimal(amount)
                    .setScale(digits)          // throws if rounding would be needed
                    .movePointRight(digits)
                    .longValueExact();
            return new Money(minor, currency);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(
                    "Invalid amount for " + currencyCode + ": " + amount, e);
        }
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(minorUnits, other.minorUnits), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(minorUnits, other.minorUnits), currency);
    }

    public boolean isNegative() {
        return minorUnits < 0;
    }

    public boolean isPositive() {
        return minorUnits > 0;
    }

    public boolean isGreaterThan(Money other) {
        return compareTo(other) > 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return Long.compare(minorUnits, other.minorUnits);
    }

    /** Human-readable form, e.g. "USD 12.34". */
    @Override
    public String toString() {
        return currency.getCurrencyCode() + " "
                + BigDecimal.valueOf(minorUnits, currency.getDefaultFractionDigits()).toPlainString();
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "Currency mismatch: " + currency + " vs " + other.currency);
        }
    }
}
