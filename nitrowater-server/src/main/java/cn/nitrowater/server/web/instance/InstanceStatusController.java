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
import cn.nitrowater.server.web.dto.InstanceStatusReq;
import cn.nitrowater.server.web.vo.InstanceStatusAck;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * V → N status reporting. The payload is kept in memory only and fanned out to browser viewers.
 */
@RestController
@RequestMapping("/api/public/instance")
@PreAuthorize("hasAuthority('SCOPE_TELEMETRY_WRITE')")
public class InstanceStatusController {

    private static final int MAX_PAYLOAD_BYTES = 2048;
    private static final long MIN_REPORT_INTERVAL_MS = 1_000L;

    private final InstanceRegistryService registries;
    private final InstanceSessionRegistry sessions;
    private final InstanceRateLimiter limiter;

    public InstanceStatusController(InstanceRegistryService registries, InstanceSessionRegistry sessions,
            InstanceRateLimiter limiter) {
        this.registries = registries;
        this.sessions = sessions;
        this.limiter = limiter;
    }

    /**
     * @param request status payload
     * @param auth    api-key authentication
     * @return acknowledgement
     */
    @PostMapping("/status")
    public ApiResponse<InstanceStatusAck> status(@Valid @RequestBody InstanceStatusReq request,
            Authentication auth) {
        InstanceCredential credential = InstanceAuthentication.credential(auth);
        InstanceKey key = new InstanceKey(credential.getKeyId(), request.instanceId());
        if (!limiter.tryAcquire(key.value() + ":status", MIN_REPORT_INTERVAL_MS)) {
            throw InstanceException.rateLimited("Status report too frequent: " + key.value());
        }
        InstanceRegistry row = registries.requireLive(credential.getKeyId(), request.instanceId());
        if (request.data() == null) {
            throw InstanceException.badProtocol("Status payload is required");
        }
        // JsonNode.toString() is already compact JSON; measuring its UTF-8 bytes avoids pulling a
        // second mapper bean into this controller just for a size guard.
        int size = request.data().toString().getBytes(StandardCharsets.UTF_8).length;
        if (size > MAX_PAYLOAD_BYTES) {
            throw InstanceException.badProtocol("Status payload exceeds 2KB");
        }
        sessions.publishStatus(InstanceKey.of(row), new InstanceSessionRegistry.StatusSnapshot(
                request.data(), request.seq(), request.timestamp(), Instant.now()));
        return ApiResponse.success(new InstanceStatusAck(true, System.currentTimeMillis()));
    }
}
