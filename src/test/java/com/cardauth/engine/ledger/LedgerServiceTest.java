package com.cardauth.engine.ledger;

import static com.cardauth.engine.money.Money.usd;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cardauth.engine.company.CompanyService;
import com.cardauth.engine.support.PostgresTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The Java ledger code, end to end against the real database. */
class LedgerServiceTest extends PostgresTestBase {

    @Autowired
    LedgerService ledger;

    @Autowired
    CompanyService companies;

    UUID companyId;
    CompanyAccounts accounts;

    @BeforeEach
    void companyWith100Dollars() {
        companyId = companies.create("Ledger Test Co").id();
        companies.fund(companyId, 10_000);
        accounts = ledger.companyAccounts(companyId).orElseThrow();
    }

    @Test
    void systemAccountsExistEvenWithoutDemoData() {
        assertThat(ledger.fundingSource()).isEqualTo(UUID.fromString("a0000000-0000-0000-0000-000000000001"));
        assertThat(ledger.networkSettlement()).isEqualTo(UUID.fromString("a0000000-0000-0000-0000-000000000002"));
    }

    @Test
    void holdThenReleaseRestoresTheBalance() {
        UUID authId = UUID.randomUUID();

        ledger.post(MoneyMovements.hold(accounts, usd(4_000), authId));
        assertThat(ledger.balances(companyId)).contains(new Balances(6_000, 4_000, "USD"));

        ledger.post(MoneyMovements.releaseHold(accounts, usd(4_000), authId));
        assertThat(ledger.balances(companyId)).contains(new Balances(10_000, 0, "USD"));
    }

    @Test
    void holdThenCaptureWithTip() {
        UUID authId = UUID.randomUUID();
        ledger.post(MoneyMovements.hold(accounts, usd(5_000), authId));

        ledger.post(MoneyMovements.capture(accounts, ledger.networkSettlement(), usd(5_000), usd(1_000), authId));

        assertThat(ledger.balances(companyId)).contains(new Balances(4_000, 0, "USD"));
    }

    @Test
    void spendingMoreThanAvailableIsInsufficientFunds() {
        assertThatThrownBy(() -> ledger.post(MoneyMovements.hold(accounts, usd(10_001), UUID.randomUUID())))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(ledger.balances(companyId)).contains(new Balances(10_000, 0, "USD"));
    }

    @Test
    void unknownCompanyHasNoAccounts() {
        assertThat(ledger.companyAccounts(UUID.randomUUID())).isEmpty();
        assertThat(ledger.balances(UUID.randomUUID())).isEmpty();
    }
}
