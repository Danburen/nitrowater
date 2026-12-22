package cn.nitrowater.server.web.instance;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.security.InstanceAuthentication;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry.CommandFrame;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry.InstanceStream;
import cn.nitrowater.server.web.sse.SseKeepAlive;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * N → V command channel: one long-lived SSE per instance, authenticated once at open time.
 */
@RestController
@RequestMapping("/api/public/instance")
@PreAuthorize("hasRole('INSTANCE')")
public class InstanceCommandStreamController {

    private final InstanceRegistryService registries;
    private final InstanceSessionRegistry sessions;
    private final TaskScheduler scheduler;

    public InstanceCommandStreamController(InstanceRegistryService registries,
            InstanceSessionRegistry sessions, TaskScheduler scheduler) {
        this.registries = registries;
        this.sessions = sessions;
        this.scheduler = scheduler;
    }

    /**
     * Opens (or resumes) the command stream. A second live connection for the same identity is a
     * clone and is rejected with {@code instance_conflict} before the SSE response starts.
     *
     * <p>The UUID travels as a query parameter because the api-key only fixes the owner: a key may
     * legally serve up to three machines, each with its own stream.</p>
     *
     * @param instanceId  V-generated UUID of the calling machine
     * @param lastEventId optional replay cursor
     * @param auth        api-key authentication
     * @return the SSE stream
     */
    @GetMapping(path = "/commands/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam("instanceId") String instanceId,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
            Authentication auth) {
        InstanceCredential credential = InstanceAuthentication.credential(auth);
        String id = InstanceIds.requireValid(instanceId);
        registries.requireLive(credential.getKeyId(), id);
        return open(new InstanceKey(credential.getKeyId(), id), lastEventId);
    }

    /** Wires emitter lifecycle, keep-alive and replay for a resolved key. */
    private SseEmitter open(InstanceKey key, String lastEventId) {
        SseEmitter emitter = new SseEmitter(InstanceSseSupport.EMITTER_TIMEOUT_MS);
        InstanceStream stream = sessions.open(key, emitter);
        AtomicReference<ScheduledFuture<?>> ping = new AtomicReference<>();
        AtomicBoolean closed = new AtomicBoolean(false);
        Runnable cleanup = () -> {
            if (closed.compareAndSet(false, true)) {
                ScheduledFuture<?> task = ping.get();
                if (task != null) {
                    task.cancel(true);
                }
                sessions.close(key, stream);
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onError(error -> cleanup.run());
        emitter.onTimeout(cleanup);
        ping.set(SseKeepAlive.start(scheduler, emitter, cleanup, InstanceSseSupport.KEEP_ALIVE_INTERVAL));
        try {
            emitter.send(SseEmitter.event().comment("connected"));
            for (CommandFrame frame : sessions.replay(key, InstanceSseSupport.lastEventId(lastEventId))) {
                emitter.send(SseEmitter.event()
                        .id(Long.toString(frame.eventId()))
                        .name("command")
                        .data(frame));
            }
        } catch (Exception ex) {
            cleanup.run();
            throw InstanceException.offline("Unable to open command stream: " + key.value());
        }
        return emitter;
    }
}
