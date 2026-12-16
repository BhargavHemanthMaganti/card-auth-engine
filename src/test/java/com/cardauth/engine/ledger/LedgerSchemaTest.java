package com.cardauth.engine.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cardauth.engine.support.PostgresTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proves the database itself protects the money, even if the Java code has a bug.
 * These tests write SQL directly, skipping the Java ledger code on purpose.
 */
class LedgerSchemaTest extends PostgresTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate tx;

    UUID fundingSource;
    UUID settlement;

    @BeforeEach
    void systemAccounts() {
        // created by migration V2
        fundingSource = systemAccount("funding_source");
        settlement = systemAccount("network_settlement");
    }

    @Test
    void fundingMovesMoneyIntoTheCompany() {
        Company acme = newCompany("Acme");

        fund(acme, 100_000);

        assertThat(balance(acme.available())).isEqualTo(100_000);
        assertThat(balance(acme.held())).isZero();
    }

    @Test
    void holdThenCaptureWithTip() {
        Company cafe = newCompany("Tip Co");
        fund(cafe, 10_000);

        // Restaurant approves $50: move it from available to held
        post("auth_hold", entry(cafe.available(), -5_000), entry(cafe.held(), 5_000));
        assertThat(balance(cafe.available())).isEqualTo(5_000);
        assertThat(balance(cafe.held())).isEqualTo(5_000);

        // Final charge is $60 with tip: the $50 hold plus $10 more from available
        post("capture",
                entry(cafe.held(), -5_000),
                entry(cafe.available(), -1_000),
                entry(settlement, 6_000));
        assertThat(balance(cafe.available())).isEqualTo(4_000);
        assertThat(balance(cafe.held())).isZero();
    }

    @Test
    void unbalancedTransactionIsRejectedAtCommit() {
        Company broken = newCompany("Broken Inc");

        assertThatThrownBy(() -> post("funding",
                entry(fundingSource, -100_000),
                entry(broken.available(), 99_999)))
                .hasStackTraceContaining("unbalanced");

        assertThat(balance(broken.available())).isZero(); // everything rolled back
    }

    @Test
    void companyCannotSpendMoreThanItHas() {
        Company small = newCompany("Small Budget LLC");
        fund(small, 4_000);

        assertThatThrownBy(() -> post("auth_hold",
                entry(small.available(), -4_001),
                entry(small.held(), 4_001)))
                .hasStackTraceContaining("no_overdraft");

        assertThat(balance(small.available())).isEqualTo(4_000);
    }

    @Test
    void twoSimultaneousHoldsCannotBothSpendTheLastDollars() throws Exception {
        Company tiny = newCompany("Tiny Coffee");
        fund(tiny, 4_000); // $40 in the bank

        // Two $30 holds fire at the same instant. Only one can fit.
        CountDownLatch startTogether = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            results.add(pool.submit(() -> {
                startTogether.await();
                try {
                    post("auth_hold", entry(tiny.available(), -3_000), entry(tiny.held(), 3_000));
                    return true;
                } catch (RuntimeException rejected) {
                    return false;
                }
            }));
        }
        startTogether.countDown();

        long approved = 0;
        for (Future<Boolean> r : results) {
            if (r.get()) approved++;
        }
        pool.shutdown();

        assertThat(approved).isEqualTo(1);
        assertThat(balance(tiny.available())).isEqualTo(1_000);
        assertThat(balance(tiny.held())).isEqualTo(3_000);
    }

    @Test
    void currenciesCannotBeMixed() {
        Company acme = newCompany("Euro Mix");
        fund(acme, 1_000);

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            UUID txnId = newTransaction("auth_hold");
            jdbc.update("""
                    INSERT INTO ledger_entries (transaction_id, account_id, amount_minor, currency)
                    VALUES (?, ?, -100, 'EUR'), (?, ?, 100, 'EUR')
                    """, txnId, acme.available(), txnId, acme.held());
        })).hasStackTraceContaining("currency mismatch");
    }

    @Test
    void ledgerHistoryCannotBeEditedOrDeleted() {
        fund(newCompany("Sneaky Corp"), 1_000);

        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entries SET amount_minor = amount_minor + 1"))
                .hasStackTraceContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_transactions"))
                .hasStackTraceContaining("append-only");
    }

    @Test
    void cachedBalancesMatchTheLedgerAndNothingIsCreatedOrDestroyed() {
        fund(newCompany("Audit Me"), 12_345);

        Integer drifted = jdbc.queryForObject("""
                SELECT count(*) FROM accounts a
                LEFT JOIN (SELECT account_id, sum(amount_minor) s
                             FROM ledger_entries GROUP BY account_id) e
                       ON e.account_id = a.id
                WHERE a.balance_minor <> COALESCE(e.s, 0)
                """, Integer.class);
        Long wholeLedger = jdbc.queryForObject(
                "SELECT COALESCE(sum(amount_minor), 0) FROM ledger_entries", Long.class);

        assertThat(drifted).isZero();
        assertThat(wholeLedger).isZero();
    }

    // ---- helpers ------------------------------------------------------

    record Company(UUID id, UUID available, UUID held) {}

    record Entry(UUID accountId, long amountMinor) {}

    static Entry entry(UUID accountId, long cents) {
        return new Entry(accountId, cents);
    }

    private Company newCompany(String name) {
        UUID id = jdbc.queryForObject(
                "INSERT INTO companies (name) VALUES (?) RETURNING id", UUID.class, name);
        UUID available = jdbc.queryForObject(
                "INSERT INTO accounts (company_id, kind) VALUES (?, 'company_available') RETURNING id",
                UUID.class, id);
        UUID held = jdbc.queryForObject(
                "INSERT INTO accounts (company_id, kind) VALUES (?, 'company_held') RETURNING id",
                UUID.class, id);
        return new Company(id, available, held);
    }

    private void fund(Company company, long cents) {
        post("funding", entry(fundingSource, -cents), entry(company.available(), cents));
    }

    /** Posts one ledger transaction in its own database transaction. */
    private void post(String kind, Entry... entries) {
        tx.executeWithoutResult(status -> {
            UUID txnId = newTransaction(kind);
            for (Entry e : entries) {
                jdbc.update("""
                        INSERT INTO ledger_entries (transaction_id, account_id, amount_minor, currency)
                        VALUES (?, ?, ?, 'USD')
                        """, txnId, e.accountId(), e.amountMinor());
            }
        });
    }

    private UUID newTransaction(String kind) {
        return jdbc.queryForObject(
                "INSERT INTO ledger_transactions (kind) VALUES (?) RETURNING id", UUID.class, kind);
    }

    private UUID systemAccount(String kind) {
        return jdbc.queryForObject(
                "SELECT id FROM accounts WHERE company_id IS NULL AND kind = ?::account_kind",
                UUID.class, kind);
    }

    private long balance(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT balance_minor FROM accounts WHERE id = ?", Long.class, accountId);
    }
}
