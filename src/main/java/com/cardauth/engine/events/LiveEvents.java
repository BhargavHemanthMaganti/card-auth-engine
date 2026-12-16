package com.cardauth.engine.events;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Pushes events (swipes, captures, refunds...) to every open dashboard over Server-Sent Events.
 *
 * <p>Sending happens on a separate thread, so a slow browser can never slow down a swipe
 * decision. Events are only published after the database transaction has committed.
 */
@Component
public class LiveEvents {

    private final List<SseEmitter> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-events");
        t.setDaemon(true);
        return t;
    });

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L); // no timeout; the browser reconnects if dropped
        listeners.add(emitter);
        emitter.onCompletion(() -> listeners.remove(emitter));
        emitter.onTimeout(() -> listeners.remove(emitter));
        emitter.onError(e -> listeners.remove(emitter));
        sender.execute(() -> send(emitter, "hello", Map.of("message", "connected")));
        return emitter;
    }

    /** Queue an event for every connected dashboard. Never blocks the caller. */
    public void publish(String type, Object payload) {
        if (listeners.isEmpty()) {
            return;
        }
        sender.execute(() -> {
            for (SseEmitter emitter : listeners) {
                send(emitter, type, payload);
            }
        });
    }

    /**
     * Publishes once the current database transaction commits (or right away if there
     * isn't one), so a dashboard never sees something that later rolled back.
     */
    public void publishAfterCommit(String type, Object payload) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish(type, payload);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publish(type, payload);
            }
        });
    }

    public int listenerCount() {
        return listeners.size();
    }

    /** Keeps idle connections open through proxies that close quiet connections. */
    @Scheduled(fixedRate = 15_000)
    void heartbeat() {
        if (listeners.isEmpty()) {
            return;
        }
        sender.execute(() -> {
            for (SseEmitter emitter : listeners) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException e) {
                    listeners.remove(emitter);
                }
            }
        });
    }

    private void send(SseEmitter emitter, String type, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(type).data(payload, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            listeners.remove(emitter); // browser went away
        }
    }
}
