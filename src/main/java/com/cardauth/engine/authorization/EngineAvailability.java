package com.cardauth.engine.authorization;

import com.cardauth.engine.error.ApiException;
import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * A switch that simulates our authorization engine going down, for the outage demo.
 *
 * <p>While it's off, real-time decisions fail with {@code 503 issuer_unavailable}, the same
 * thing a card network sees when an issuer stops answering. Batch traffic (captures,
 * refunds) keeps flowing, like real clearing files do.
 */
@Component
public class EngineAvailability {

    /** null = online; otherwise when the outage started. */
    private final AtomicReference<OffsetDateTime> offlineSince = new AtomicReference<>();

    public boolean isOnline() {
        return offlineSince.get() == null;
    }

    public OffsetDateTime offlineSince() {
        return offlineSince.get();
    }

    public void takeOffline() {
        offlineSince.compareAndSet(null, OffsetDateTime.now());
    }

    public void bringOnline() {
        offlineSince.set(null);
    }

    public void requireOnline() {
        if (!isOnline()) {
            throw new EngineOfflineException();
        }
    }

    public static class EngineOfflineException extends ApiException {
        public EngineOfflineException() {
            super(HttpStatus.SERVICE_UNAVAILABLE, "issuer_unavailable",
                    "The authorization engine is offline. The card network will stand in.");
        }
    }
}
