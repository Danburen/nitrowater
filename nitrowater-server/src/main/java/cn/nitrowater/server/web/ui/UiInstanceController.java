package cn.nitrowater.server.web.ui;

import cn.nitrowater.core.infrastructure.security.CurrentUser;
import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry;
import cn.nitrowater.server.web.vo.UiInstanceResp;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Browser instance list: persisted registry metadata joined with the in-memory connection state.
 */
@RestController
@RequestMapping("/api/ui")
public class UiInstanceController {

    private final InstanceRegistryService registries;
    private final InstanceSessionRegistry sessions;

    public UiInstanceController(InstanceRegistryService registries, InstanceSessionRegistry sessions) {
        this.registries = registries;
        this.sessions = sessions;
    }

    /**
     * @param keyword optional name / UUID filter
     * @param auth    browser session (admins see all instances, users only their own)
     * @return the visible instances with live status
     */
    @GetMapping("/instances")
    public ApiResponse<List<UiInstanceResp>> instances(
            @RequestParam(name = "q", required = false) String keyword, Authentication auth) {
        long uid = CurrentUser.requireUid(auth);
        Long ownerFilter = UiAccess.isAdmin(auth) ? null : uid;
        List<UiInstanceResp> result = registries.listForUi(ownerFilter, keyword).stream()
                .map(row -> toResp(row))
                .toList();
        return ApiResponse.success(result);
    }

    private UiInstanceResp toResp(InstanceRegistry row) {
        InstanceKey key = InstanceKey.of(row);
        InstanceSessionRegistry.StatusSnapshot snapshot = sessions.snapshot(key);
        return new UiInstanceResp(
                row.getInstanceId(),
                row.getDisplayName(),
                row.getKeyId(),
                row.getOwnerUid(),
                row.getBootId(),
                row.getLastSeenAt(),
                sessions.hasStream(key),
                sessions.viewers(key),
                snapshot == null ? null : snapshot.data());
    }
}
