package com.cardauth.engine.simulator;

import com.cardauth.engine.authorization.AuthorizationRequest;
import com.cardauth.engine.authorization.AuthorizationResponse;
import com.cardauth.engine.authorization.AuthorizationService;
import com.cardauth.engine.authorization.ClearingService;
import com.cardauth.engine.authorization.EngineAvailability;
import com.cardauth.engine.network.CardNetworkGateway;
import com.cardauth.engine.network.CardNetworkGateway.CatchUp;
import com.cardauth.engine.network.CardNetworkGateway.NetworkResult;
import com.cardauth.engine.network.CardNetworkGateway.StandInResult;
import com.cardauth.engine.network.CardNetworkGateway.Synced;
import com.cardauth.engine.network.Reconciliation;
import com.cardauth.engine.config.AppProperties;
import com.cardauth.engine.error.ApiException;
import com.cardauth.engine.ledger.LedgerHealth;
import com.cardauth.engine.ledger.LedgerService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * A fake card network. It sends realistic swipes to the real authorization code (the same
 * code path as {@code POST /network/authorizations}) and, like a real network, follows up
 * a few seconds later with a final charge (often with a tip) or a cancellation.
 */
@Service
public class CardNetworkSimulator {

    private static final Logger log = LoggerFactory.getLogger(CardNetworkSimulator.class);

    /** Merchant category codes: 5817 digital goods, 5734 software, 4511 airlines, 7011 hotels,
     *  5812 restaurants, 4121 rideshare, 5411 grocery, 5813 bars, 7995 gambling. */
    record Merchant(String name, String mcc, long minMinor, long maxMinor) {
    }

    static final List<Merchant> MERCHANTS = List.of(
            new Merchant("Figma", "5817", 1_500, 7_500),
            new Merchant("GitHub", "5817", 400, 2_100),
            new Merchant("JetBrains", "5734", 2_500, 25_000),
            new Merchant("United Airlines", "4511", 15_000, 90_000),
            new Merchant("Marriott", "7011", 12_000, 60_000),
            new Merchant("Blue Bottle Coffee", "5812", 450, 1_800),
            new Merchant("Nopa", "5812", 3_500, 16_000),
            new Merchant("Uber", "4121", 900, 6_500),
            new Merchant("Whole Foods", "5411", 1_500, 12_000),
            new Merchant("The Rusty Nail Bar", "5813", 1_200, 8_000),
            new Merchant("Lucky Spins Casino", "7995", 5_000, 50_000));

    /**
     * @param response the engine's answer, or null if the engine was down
     * @param standIn  the network's own answer when the engine was down, else null
     */
    public record SimulatedSwipe(AuthorizationRequest request, AuthorizationResponse response, StandInResult standIn) {

        public boolean approved() {
            return response != null ? response.approved() : standIn.approved();
        }
    }

    public record DoubleSwipeResult(
            AuthorizationRequest request,
            AuthorizationResponse first,
            AuthorizationResponse second,
            boolean sameAnswer,
            long authorizationsCreated) {
    }

    public record StressResult(
            int sent,
            int approved,
            int declined,
            int errors,
            int duplicatesSent,
            boolean duplicatesAllGotSameAnswer,
            long uniqueSwipes,
            long authorizationsCreated,
            Map<String, Integer> declineReasons,
            double p50Ms,
            double p99Ms,
            double maxMs,
            long elapsedMs,
            long swipesPerSecond,
            LedgerHealth ledger) {
    }

    private final AuthorizationService authorizations;
    private final CardNetworkGateway network;
    private final EngineAvailability availability;
    private final ClearingService clearing;
    private final LedgerService ledger;
    private final JdbcClient jdbc;
    private final AppProperties properties;
    private final AtomicBoolean autoTraffic;
    private final ScheduledExecutorService followUps = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "network-follow-ups");
        t.setDaemon(true);
        return t;
    });

    public CardNetworkSimulator(AuthorizationService authorizations, CardNetworkGateway network,
                                EngineAvailability availability, ClearingService clearing,
                                LedgerService ledger, JdbcClient jdbc, AppProperties properties) {
        this.authorizations = authorizations;
        this.network = network;
        this.availability = availability;
        this.clearing = clearing;
        this.ledger = ledger;
        this.jdbc = jdbc;
        this.properties = properties;
        this.autoTraffic = new AtomicBoolean(properties.simulator().autoStart());
    }

    // ---- one swipe ------------------------------------------------------

    /**
     * Swipes a card (random if null) at a random merchant, then follows up like a real network.
     * If the engine is down, the network stands in and the follow-up waits until we catch up.
     */
    public SimulatedSwipe swipe(UUID cardId) {
        Merchant merchant = randomMerchant();
        return send(newRequest("sim_", cardId != null ? cardId : randomCardId(), merchant));
    }

    /** A payment from the phone terminal: the person picked the merchant and amount. */
    public SimulatedSwipe tap(UUID cardId, String merchantName, String mcc, long amountMinor) {
        AuthorizationRequest request = new AuthorizationRequest("tap_" + UUID.randomUUID(), cardId, amountMinor, "USD",
                new AuthorizationRequest.Merchant(merchantName, mcc, "US"));
        return send(request);
    }

    private SimulatedSwipe send(AuthorizationRequest request) {
        NetworkResult result = network.send(request);
        if (result.engineResponse() != null && result.engineResponse().approved()) {
            scheduleFollowUp(result.engineResponse().authorizationId(), request.amountMinor(), tips(request));
        }
        return new SimulatedSwipe(request, result.engineResponse(), result.standIn());
    }

    /**
     * Brings the engine back, syncs the network's stand-in decisions, and then follows up
     * the approved ones with final charges, like after any approval.
     */
    public Reconciliation bringEngineBack() {
        CatchUp catchUp = network.bringEngineBack();
        for (Synced s : catchUp.synced()) {
            if (s.result().standInApproved()) {
                AuthorizationRequest r = s.advice().request();
                scheduleFollowUp(s.result().authorizationId(), r.amountMinor(), tips(r));
            }
        }
        return catchUp.report();
    }

    private static boolean tips(AuthorizationRequest request) {
        return TIP_MCCS.contains(request.merchant().mcc());
    }

    /**
     * 75%: final charge a few seconds later (restaurants, rides and bars add a 10-20% tip).
     * 10%: cancelled. 15%: never charged, so the hold expires after N days.
     */
    /** Restaurants, rideshare and bars: the final charge usually includes a tip. */
    static final java.util.Set<String> TIP_MCCS = java.util.Set.of("5812", "4121", "5813");

    private void scheduleFollowUp(UUID authorizationId, long amountMinor, boolean tips) {
        long delayMs = ThreadLocalRandom.current().nextLong(2_000, 6_000);
        followUps.schedule(() -> {
            double roll = ThreadLocalRandom.current().nextDouble();
            try {
                if (roll < 0.75) {
                    long tipPercent = tips ? ThreadLocalRandom.current().nextLong(10, 21) : 0;
                    long finalAmount = amountMinor + amountMinor * tipPercent / 100;
                    clearing.capture(authorizationId, "cap_" + UUID.randomUUID(), finalAmount, true);
                } else if (roll < 0.85) {
                    clearing.reverse(authorizationId);
                }
            } catch (RuntimeException e) {
                // e.g. the tip needs more money than the company has left; a real network would retry
                log.debug("Simulated follow-up for {} failed: {}", authorizationId, e.getMessage());
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    // ---- the same swipe twice at the same instant ----------------------

    public DoubleSwipeResult doubleSwipe(UUID cardId) {
        requireEngineOnline();
        AuthorizationRequest request = newRequest("dup_", cardId != null ? cardId : randomCardId(), randomMerchant());
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<AuthorizationResponse> a = pool.submit(() -> {
                go.await();
                return authorizations.authorize(request);
            });
            Future<AuthorizationResponse> b = pool.submit(() -> {
                go.await();
                return authorizations.authorize(request);
            });
            go.countDown();
            AuthorizationResponse first = a.get();
            AuthorizationResponse second = b.get();
            long created = countAuthorizations(request.networkAuthId());
            return new DoubleSwipeResult(request, first, second,
                    first.authorizationId().equals(second.authorizationId()), created);
        } catch (Exception e) {
            throw unwrap(e);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- stress test ----------------------------------------------------

    /**
     * Fires {@code count} swipes from {@code concurrency} threads at once, across every card,
     * with about 5% exact duplicates mixed in. Then checks the books.
     */
    public StressResult stress(int count, int concurrency) {
        requireEngineOnline();
        int total = Math.clamp(count, 1, properties.simulator().maxStressCount());
        int threads = Math.clamp(concurrency, 1, 64);
        List<UUID> cards = jdbc.sql("SELECT id FROM cards").query((rs, row) -> rs.getObject("id", UUID.class)).list();
        if (cards.isEmpty()) {
            throw noCards();
        }

        // Build the requests up front: mostly new swipes, ~5% exact repeats of an earlier one
        String prefix = "stress_" + UUID.randomUUID().toString().substring(0, 8) + "_";
        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<AuthorizationRequest> requests = new ArrayList<>(total);
        int duplicates = 0;
        for (int i = 0; i < total; i++) {
            if (i > 0 && random.nextDouble() < 0.05) {
                requests.add(requests.get(random.nextInt(i)));
                duplicates++;
            } else {
                requests.add(newRequest(prefix, cards.get(random.nextInt(cards.size())), randomMerchant()));
            }
        }

        AuthorizationResponse[] responses = new AuthorizationResponse[total];
        double[] latencies = new double[total];
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        long started = System.nanoTime();
        try {
            List<Future<?>> futures = new ArrayList<>(total);
            for (int i = 0; i < total; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    go.await();
                    long t0 = System.nanoTime();
                    try {
                        responses[index] = authorizations.authorize(requests.get(index));
                    } finally {
                        latencies[index] = (System.nanoTime() - t0) / 1_000_000.0;
                    }
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception ignored) {
                    // counted as an error below (its response slot stays null)
                }
            }
        } finally {
            pool.shutdownNow();
        }
        long elapsedMs = Math.max(1, (System.nanoTime() - started) / 1_000_000);

        int approved = 0;
        int declined = 0;
        int errors = 0;
        Map<String, Integer> reasons = new TreeMap<>();
        Map<String, Set<UUID>> answersPerSwipe = new HashMap<>();
        for (int i = 0; i < total; i++) {
            AuthorizationResponse r = responses[i];
            if (r == null) {
                errors++;
                continue;
            }
            if (r.approved()) {
                approved++;
            } else {
                declined++;
                reasons.merge(r.declineReason().dbValue(), 1, Integer::sum);
            }
            answersPerSwipe.computeIfAbsent(requests.get(i).networkAuthId(), k -> new HashSet<>())
                    .add(r.authorizationId());
        }
        boolean sameAnswers = answersPerSwipe.values().stream().allMatch(ids -> ids.size() == 1);
        long unique = requests.stream().map(AuthorizationRequest::networkAuthId).distinct().count();
        long created = jdbc.sql("SELECT count(*) AS n FROM authorizations WHERE network_auth_id LIKE :prefix")
                .param("prefix", prefix + "%")
                .query((rs, row) -> rs.getLong("n"))
                .single();

        double[] sorted = latencies.clone();
        Arrays.sort(sorted);
        return new StressResult(total, approved, declined, errors, duplicates, sameAnswers, unique, created,
                reasons, percentile(sorted, 50), percentile(sorted, 99), round(sorted[sorted.length - 1]),
                elapsedMs, total * 1000L / elapsedMs, ledger.health());
    }

    // ---- automatic background traffic ------------------------------------

    public boolean isAutoTraffic() {
        return autoTraffic.get();
    }

    public void setAutoTraffic(boolean enabled) {
        autoTraffic.set(enabled);
    }

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "${app.simulator.interval-ms}")
    void autoTick() {
        if (!autoTraffic.get()) {
            return;
        }
        try {
            swipe(null);
        } catch (RuntimeException e) {
            log.debug("Auto swipe failed: {}", e.getMessage());
        }
    }

    // ---- helpers --------------------------------------------------------

    private static AuthorizationRequest newRequest(String idPrefix, UUID cardId, Merchant merchant) {
        long amount = ThreadLocalRandom.current().nextLong(merchant.minMinor(), merchant.maxMinor() + 1);
        return new AuthorizationRequest(
                idPrefix + UUID.randomUUID(), cardId, amount, "USD",
                new AuthorizationRequest.Merchant(merchant.name(), merchant.mcc(), "US"));
    }

    private static Merchant randomMerchant() {
        return MERCHANTS.get(ThreadLocalRandom.current().nextInt(MERCHANTS.size()));
    }

    private UUID randomCardId() {
        return jdbc.sql("SELECT id FROM cards ORDER BY random() LIMIT 1")
                .query((rs, row) -> rs.getObject("id", UUID.class))
                .optional()
                .orElseThrow(CardNetworkSimulator::noCards);
    }

    private long countAuthorizations(String networkAuthId) {
        return jdbc.sql("SELECT count(*) AS n FROM authorizations WHERE network_auth_id = :id")
                .param("id", networkAuthId)
                .query((rs, row) -> rs.getLong("n"))
                .single();
    }

    private void requireEngineOnline() {
        if (!availability.isOnline()) {
            throw new ApiException(HttpStatus.CONFLICT, "engine_offline",
                    "The engine is offline. Bring it back first; this demo needs it answering.");
        }
    }

    private static ApiException noCards() {
        return new ApiException(HttpStatus.CONFLICT, "no_cards", "There are no cards yet. Create one first.");
    }

    private static RuntimeException unwrap(Exception e) {
        Throwable cause = e.getCause() != null ? e.getCause() : e;
        return cause instanceof RuntimeException re ? re : new IllegalStateException(cause);
    }

    static double percentile(double[] sorted, int p) {
        int index = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return round(sorted[Math.max(0, Math.min(index, sorted.length - 1))]);
    }

    private static double round(double ms) {
        return Math.round(ms * 100) / 100.0;
    }
}
