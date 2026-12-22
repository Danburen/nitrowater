package cn.nitrowater.server.web.instance;

import java.time.Duration;

/** Small helpers shared by the VeloChatX command stream controller. */
public final class InstanceSseSupport {

    /** BFF's async request timeout is 180s; emitters close at 150s and clients reconnect. */
    public static final long EMITTER_TIMEOUT_MS = 150_000L;

    /**
     * Short keep-alive interval for plugin streams: a restart leaves a dead TCP stream behind
     * until a write fails, so a 5s ping releases the stale session in ~10s and lets the restarted
     * plugin reconnect with the same instance id.
     */
    public static final Duration KEEP_ALIVE_INTERVAL = Duration.ofSeconds(5);

    private InstanceSseSupport() {
    }

    /**
     * @param value {@code Last-Event-ID} header, possibly {@code null}
     * @return the parsed id, or {@code -1} when absent / malformed
     */
    public static long lastEventId(String value) {
        if (value == null || value.isBlank()) {
            return -1L;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }
}
