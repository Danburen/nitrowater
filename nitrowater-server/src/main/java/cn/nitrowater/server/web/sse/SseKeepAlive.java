package cn.nitrowater.server.web.sse;

import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;

/**
 * Comment-frame keep-alive shared by every SSE endpoint of this service.
 *
 * <p>An SSE connection can sit idle far longer than any proxy tolerates: nginx's
 * {@code proxy_read_timeout} and an ALB's idle timeout both default to 60s, while an agent turn says
 * nothing for tens of seconds when a tool runs. A comment line every {@link #INTERVAL} keeps the
 * socket warm without touching the event stream, because browsers ignore lines that start with a
 * colon.</p>
 */
public final class SseKeepAlive {

    /** Well inside the 60s proxy default, so one lost frame still leaves a second chance. */
    private static final Duration INTERVAL = Duration.ofSeconds(20);

    private SseKeepAlive() {
    }

    /**
     * Starts the keep-alive.
     *
     * @param scheduler the dedicated SSE scheduler (no business work runs on these threads)
     * @param emitter   the open response
     * @param onFailure releases the stream; called when a comment can no longer be written
     * @return the scheduled task, to be cancelled once the stream ends normally
     */
    public static ScheduledFuture<?> start(TaskScheduler scheduler, SseEmitter emitter, Runnable onFailure) {
        return start(scheduler, emitter, onFailure, INTERVAL);
    }

    /**
     * Starts the keep-alive with an explicit interval (shorter intervals release stale streams
     * sooner, e.g. after a proxy restart).
     *
     * @param scheduler the dedicated SSE scheduler (no business work runs on these threads)
     * @param emitter   the open response
     * @param onFailure releases the stream; called when a comment can no longer be written
     * @param interval  delay between comment frames
     * @return the scheduled task, to be cancelled once the stream ends normally
     */
    public static ScheduledFuture<?> start(TaskScheduler scheduler, SseEmitter emitter, Runnable onFailure,
            Duration interval) {
        return scheduler.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (Exception ex) {
                onFailure.run();
            }
        }, interval);
    }
}
