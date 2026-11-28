package cn.nitrowater.server.web.instance;

import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.security.InstanceAuthentication;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceRateLimiter;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry;
import cn.nitrowater.server.web.dto.InstanceHeartbeatReq;
import cn.nitrowater.server.web.vo.InstanceHeartbeatResp;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * V → N heartbeat: first-bind registration plus the viewer-driven status gate.
 */
@RestController
@RequestMapping("/api/public/instance")
@PreAuthorize("hasRole('INSTANCE')")
public class InstanceHeartbeatController {

    private static final long MIN_HEARTBEAT_INTERVAL_MS = 5_000L;
    private static final int IDLE_INTERVAL_MS = 30_000;
    private static final int ACTIVE_INTERVAL_MS = 5_000;

    private final InstanceRegistryService registries;
    private final InstanceSessionRegistry sessions;
    private final InstanceRateLimiter limiter;

    public InstanceHeartbeatController(InstanceRegistryService registries,
            InstanceSessionRegistry sessions, InstanceRateLimiter limiter) {
        this.registries = registries;
        this.sessions = sessions;
        this.limiter = limiter;
    }

    /**
     * Registers the instance on first contact and tells V whether to report status every 5s.
     *
     * @param request   heartbeat payload
     * @param auth      api-key authentication
     * @return the masked identity, display name and reporting interval
     */
    @PostMapping("/heartbeat")
    public ApiResponse<InstanceHeartbeatResp> heartbeat(@Valid @RequestBody InstanceHeartbeatReq request,
            Authentication auth) {
        InstanceCredential credential = InstanceAuthentication.credential(auth);
        InstanceKey key = new InstanceKey(credential.getKeyId(), request.instanceId());
        if (!limiter.tryAcquire(key.value() + ":heartbeat", MIN_HEARTBEAT_INTERVAL_MS)) {
            throw InstanceException.rateLimited("Heartbeat too frequent: " + key.value());
        }
        InstanceRegistry row = registries.register(credential, request.instanceId(), request.bootId());
        int viewers = sessions.viewers(key);
        InstanceSessionRegistry.StatusSnapshot snapshot = sessions.snapshot(key);
        return ApiResponse.success(new InstanceHeartbeatResp(
                1,
                row.getInstanceId(),
                row.getDisplayName(),
                System.currentTimeMillis(),
                viewers,
                viewers > 0 ? ACTIVE_INTERVAL_MS : IDLE_INTERVAL_MS,
                snapshot == null ? "IDLE" : "ACTIVE"));
    }
}
