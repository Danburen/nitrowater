package cn.nitrowater.server.web.instance;

import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;

/** Small helpers shared by the two SSE controllers (V command stream and browser stream). */
public final class InstanceSseSupport {

    /** BFF's async request timeout is 180s; emitters close at 150s and clients reconnect. */
    public static final long EMITTER_TIMEOUT_MS = 150_000L;

    private static final Duration PING_INTERVAL = Duration.ofSeconds(20);

    private InstanceSseSupport() {
    }

    /**
     * Starts periodic comment frames so proxies do not treat an idle SSE as dead.
     *
     * @param scheduler the dedicated scheduler bean
     * @param emitter   the SSE response
     * @param cleanup   closes the stream and cancels the ping
     * @return the scheduled task handle
     */
    public static ScheduledFuture<?> ping(TaskScheduler scheduler, SseEmitter emitter, Runnable cleanup) {
        return scheduler.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (Exception ex) {
                cleanup.run();
            }
        }, PING_INTERVAL);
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
