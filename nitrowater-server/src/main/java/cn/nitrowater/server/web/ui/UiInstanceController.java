package cn.nitrowater.server.web.ui;

import cn.nitrowater.core.infrastructure.security.CurrentUser;
import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.service.instance.InstanceCommandService;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry;
import cn.nitrowater.server.web.instance.InstanceIds;
import cn.nitrowater.server.web.vo.UiInstanceResp;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * Browser instance surface: registry metadata plus the online connection signal and an on-demand
 * read-only status query. Continuous monitoring and command dispatch have been removed.
 */
@RestController
@RequestMapping("/api/ui")
public class UiInstanceController {

    private final InstanceRegistryService registries;
    private final InstanceSessionRegistry sessions;
    private final InstanceCommandService commands;
    private final boolean integrationEnabled;

    public UiInstanceController(InstanceRegistryService registries, InstanceSessionRegistry sessions,
            InstanceCommandService commands,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled) {
        this.registries = registries;
        this.sessions = sessions;
        this.commands = commands;
        this.integrationEnabled = integrationEnabled;
    }

    /**
     * @param keyword optional name / UUID filter
     * @param auth    browser session (admins see all instances, users only their own)
     * @return the visible instances with online state
     */
    @GetMapping("/instances")
    public ApiResponse<List<UiInstanceResp>> instances(
            @RequestParam(name = "q", required = false) String keyword, Authentication auth) {
        long uid = CurrentUser.requireUid(auth);
        Long ownerFilter = UiAccess.isAdmin(auth) ? null : uid;
        List<UiInstanceResp> result = registries.listForUi(ownerFilter, keyword).stream()
                .map(this::toResp)
                .toList();
        return ApiResponse.success(result);
    }

    /**
     * Queries the read-only {@code status} RPC of one visible instance on demand.
     *
     * @param instanceId instance UUID
     * @param auth       browser session (admins may query any instance, users only their own)
     * @return V's minimal status snapshot (state, onlinePlayers, pluginVersion, proxyVersion)
     */
    @GetMapping("/instances/{instanceId}/status")
    public ApiResponse<JsonNode> status(@PathVariable String instanceId, Authentication auth) {
        if (!integrationEnabled) {
            throw InstanceException.disabled("VeloChatX instance integration is disabled");
        }
        long uid = CurrentUser.requireUid(auth);
        String id = InstanceIds.requireValid(instanceId);
        InstanceRegistry row = UiAccess.isAdmin(auth)
                ? registries.requireAnyLive(id)
                : registries.requireOwned(uid, id);
        InstanceSessionRegistry.CommandResult result = commands.queryStatus(row, null);
        if (!"OK".equalsIgnoreCase(result.result())) {
            String reason = result.error() == null || result.error().isBlank()
                    ? "Instance rejected status query: " + id
                    : result.error();
            throw InstanceException.offline(reason);
        }
        return ApiResponse.success(result.data());
    }

    private UiInstanceResp toResp(InstanceRegistry row) {
        InstanceKey key = InstanceKey.of(row);
        return new UiInstanceResp(
                row.getInstanceId(),
                row.getDisplayName(),
                row.getKeyId(),
                row.getOwnerUid(),
                row.getBootId(),
                row.getLastSeenAt(),
                sessions.hasStream(key));
    }
}
