package com.cardauth.engine.authorization;

import com.cardauth.engine.authorization.AuthorizationRepository.AuthorizationRecord;
import com.cardauth.engine.events.LiveEvents;
import com.cardauth.engine.events.SwipeEvent;
import com.cardauth.engine.ledger.LedgerService;
import com.cardauth.engine.ledger.MoneyMovements;
import com.cardauth.engine.money.Money;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every minute: holds that were never charged within {@code hold-expiry-days} are released,
 * so the company gets that money back.
 *
 * <p>Works in batches of 100 with {@code FOR UPDATE SKIP LOCKED}, so it's safe to run
 * on several servers at once: each batch only takes rows nobody else is holding.
 */
@Component
public class HoldExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(HoldExpiryJob.class);
    static final int BATCH_SIZE = 100;

    private final AuthorizationRepository authorizations;
    private final LedgerService ledger;
    private final TransactionTemplate tx;
    private final LiveEvents events;

    public HoldExpiryJob(AuthorizationRepository authorizations, LedgerService ledger,
                         TransactionTemplate tx, LiveEvents events) {
        this.authorizations = authorizations;
        this.ledger = ledger;
        this.tx = tx;
        this.events = events;
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT1M")
    void run() {
        int released = releaseExpiredHolds();
        if (released > 0) {
            log.info("Released {} expired holds", released);
        }
    }

    /** @return how many authorizations were expired */
    public int releaseExpiredHolds() {
        int total = 0;
        while (true) {
            List<UUID> batch = tx.execute(s -> expireBatch());
            for (UUID id : batch) {
                publish(id);
            }
            total += batch.size();
            if (batch.size() < BATCH_SIZE) {
                return total;
            }
        }
    }

    private List<UUID> expireBatch() {
        List<UUID> done = new ArrayList<>();
        for (AuthorizationRecord auth : authorizations.lockExpiredHolds(BATCH_SIZE)) {
            if (auth.heldMinor() > 0) {
                ledger.post(MoneyMovements.releaseHold(
                        ledger.companyAccounts(auth.companyId()).orElseThrow(),
                        Money.of(auth.heldMinor(), auth.currency()),
                        auth.id()));
            }
            AuthStatus status = auth.capturedMinor() == 0 ? AuthStatus.EXPIRED : AuthStatus.CAPTURED;
            authorizations.updateMoney(auth.id(), status, 0, auth.capturedMinor(), auth.refundedMinor());
            done.add(auth.id());
        }
        return done;
    }

    private void publish(UUID id) {
        authorizations.findView(id).ifPresent(view -> events.publish("expiry", new SwipeEvent(
                "expiry", view.id(), view.networkAuthId(), view.cardId(), view.cardLast4(),
                view.cardholderName(), view.companyId(), view.merchantName(), view.mcc(),
                view.amountMinor(), view.currency(), view.approved(), null, view.status(),
                view.decisionMs(), null, OffsetDateTime.now())));
    }
}
