package com.cardauth.engine.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void parsesDecimalStringsIntoCents() {
        assertThat(Money.parse("12.34", "USD").minorUnits()).isEqualTo(1234);
        assertThat(Money.parse("0.10", "USD").minorUnits()).isEqualTo(10);
        assertThat(Money.parse("5", "USD").minorUnits()).isEqualTo(500);
    }

    @Test
    void respectsCurrenciesWithoutCents() {
        assertThat(Money.parse("500", "JPY").minorUnits()).isEqualTo(500);
    }

    @Test
    void rejectsFractionsOfACent() {
        assertThatThrownBy(() -> Money.parse("1.234", "USD"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void additionIsExactWhereDoublesAreNot() {
        Money sum = Money.parse("0.10", "USD").plus(Money.parse("0.20", "USD"));
        assertThat(sum).isEqualTo(Money.parse("0.30", "USD"));
    }

    @Test
    void refusesToMixCurrencies() {
        assertThatThrownBy(() -> Money.usd(100).plus(Money.of(100, "EUR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Currency mismatch");
    }

    @Test
    void overflowThrowsInsteadOfWrappingAround() {
        assertThatThrownBy(() -> Money.usd(Long.MAX_VALUE).plus(Money.usd(1)))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void formatsForHumans() {
        assertThat(Money.usd(123456)).hasToString("USD 1234.56");
        assertThat(Money.usd(-5)).hasToString("USD -0.05");
    }
}
