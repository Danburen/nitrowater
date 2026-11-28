package cn.nitrowater.server.service.instance;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal per-client floor limiter for instance heartbeat / status reports.
 *
 * <p>Intentional in-memory and per-process: the deployment is a single server replica, and the goal is
 * only to stop a buggy plugin from flooding the API. A distributed limiter would need Redis and is
 * unnecessary at this scale.</p>
 */
@Component
public final class InstanceRateLimiter {

    private final ConcurrentHashMap<String, Instant> lastAllowed = new ConcurrentHashMap<>();

    /**
     * @param clientKey limiter bucket (instance identity + operation)
     * @param minIntervalMs minimum gap between two allowed calls
     * @return whether this call may proceed
     */
    public boolean tryAcquire(String clientKey, long minIntervalMs) {
        Instant now = Instant.now();
        Instant previous = lastAllowed.putIfAbsent(clientKey, now);
        if (previous == null) {
            return true;
        }
        if (now.toEpochMilli() - previous.toEpochMilli() >= minIntervalMs) {
            return lastAllowed.replace(clientKey, previous, now);
        }
        return false;
    }

    /** Forgets a bucket, e.g. after an instance is removed. */
    public void forget(String clientKey) {
        lastAllowed.remove(clientKey);
    }
}
