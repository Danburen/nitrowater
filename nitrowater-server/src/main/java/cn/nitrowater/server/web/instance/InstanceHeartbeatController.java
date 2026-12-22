package cn.nitrowater.server.web.instance;

import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.security.InstanceAuthentication;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceRateLimiter;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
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
 * V → N heartbeat: first-bind registration and display-name sync.
 */
@RestController
@RequestMapping("/api/public/instance")
@PreAuthorize("hasRole('INSTANCE')")
public class InstanceHeartbeatController {

    private static final long MIN_HEARTBEAT_INTERVAL_MS = 5_000L;

    private final InstanceRegistryService registries;
    private final InstanceRateLimiter limiter;

    public InstanceHeartbeatController(InstanceRegistryService registries, InstanceRateLimiter limiter) {
        this.registries = registries;
        this.limiter = limiter;
    }

    /**
     * Registers the instance on first contact and echoes its display name.
     *
     * @param request heartbeat payload
     * @param auth    api-key authentication
     * @return the instance identity and assigned display name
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
        return ApiResponse.success(new InstanceHeartbeatResp(
                1,
                row.getInstanceId(),
                row.getDisplayName(),
                System.currentTimeMillis(),
                "RUNNING"));
    }
}
