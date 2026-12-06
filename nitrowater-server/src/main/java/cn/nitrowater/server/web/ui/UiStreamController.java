package cn.nitrowater.server.web.ui;

import cn.nitrowater.core.infrastructure.security.CurrentUser;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry;
import cn.nitrowater.server.web.instance.InstanceIds;
import cn.nitrowater.server.web.instance.InstanceSseSupport;
import cn.nitrowater.server.web.sse.SseKeepAlive;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Browser → N event stream (OIDC session + JWT, not an api-key).
 *
 * <p>Opening a viewer increments the instance's viewer count, which V learns on its next heartbeat
 * and uses to switch status reporting from 30s to 5s.</p>
 *
 * <p>The integration kill switch is enforced at the BFF edge as well; this check keeps a direct
 * call to the resource server from opening a dead viewer stream when integration is off.</p>
 */
@RestController
@RequestMapping("/api/ui")
public class UiStreamController {

    private final InstanceRegistryService registries;
    private final InstanceSessionRegistry sessions;
    private final TaskScheduler scheduler;
    private final boolean integrationEnabled;

    public UiStreamController(InstanceRegistryService registries, InstanceSessionRegistry sessions,
            TaskScheduler scheduler,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled) {
        this.registries = registries;
        this.sessions = sessions;
        this.scheduler = scheduler;
        this.integrationEnabled = integrationEnabled;
    }

    /**
     * @param instanceId instance UUID to watch
     * @param auth       browser session
     * @return SSE stream carrying {@code status} and {@code command_result} events
     */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam("instanceId") String instanceId, Authentication auth) {
        if (!integrationEnabled) {
            throw InstanceException.disabled("VeloChatX instance integration is disabled");
        }
        long uid = CurrentUser.requireUid(auth);
        String id = InstanceIds.requireValid(instanceId);
        InstanceRegistry row = UiAccess.isAdmin(auth)
                ? registries.requireAnyLive(id)
                : registries.requireOwned(uid, id);
        InstanceKey key = InstanceKey.of(row);

        SseEmitter emitter = new SseEmitter(InstanceSseSupport.EMITTER_TIMEOUT_MS);
        sessions.addViewer(key, emitter);
        AtomicReference<ScheduledFuture<?>> ping = new AtomicReference<>();
        AtomicBoolean closed = new AtomicBoolean(false);
        Runnable cleanup = () -> {
            if (closed.compareAndSet(false, true)) {
                ScheduledFuture<?> task = ping.get();
                if (task != null) {
                    task.cancel(true);
                }
                sessions.removeViewer(key, emitter);
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onError(error -> cleanup.run());
        emitter.onTimeout(cleanup);
        ping.set(SseKeepAlive.start(scheduler, emitter, cleanup));
        try {
            InstanceSessionRegistry.StatusSnapshot snapshot = sessions.snapshot(key);
            if (snapshot != null) {
                emitter.send(SseEmitter.event().name("status").data(snapshot));
            }
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (Exception ex) {
            cleanup.run();
            throw InstanceException.offline("Unable to open browser stream: " + key.value());
        }
        return emitter;
    }
}
