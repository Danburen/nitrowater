package cn.nitrowater.server.web.ui;

import cn.nitrowater.core.infrastructure.security.CurrentUser;
import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.service.instance.InstanceCredentialService;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.service.instance.MonitoringService;
import cn.nitrowater.server.web.dto.UiCommandReq;
import cn.nitrowater.server.web.instance.InstanceIds;
import cn.nitrowater.server.web.vo.UiCommandResp;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Browser command dispatch. The command itself is delivered over V's long-lived SSE, while the
 * result arrives asynchronously via the result POST and is pushed back on the browser stream.
 *
 * <p>Every signed-in user may command their own instances; admins may command any live instance.
 * The ownership check is done here against the browser session, never against a request field.</p>
 */
@RestController
@RequestMapping("/api/ui")
public class UiCommandController {

    private final InstanceRegistryService registries;
    private final InstanceCredentialService credentials;
    private final MonitoringService monitoring;
    private final boolean integrationEnabled;

    public UiCommandController(InstanceRegistryService registries, InstanceCredentialService credentials,
            MonitoringService monitoring,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled) {
        this.registries = registries;
        this.credentials = credentials;
        this.monitoring = monitoring;
        this.integrationEnabled = integrationEnabled;
    }

    /**
     * @param request target instance, method and parameters
     * @param auth    browser session (admins see all instances, users only their own)
     * @return the accepted command id (HTTP 202)
     */
    @PostMapping("/commands")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<UiCommandResp> command(@Valid @RequestBody UiCommandReq request, Authentication auth) {
        if (!integrationEnabled) {
            throw InstanceException.disabled("VeloChatX instance integration is disabled");
        }
        long uid = CurrentUser.requireUid(auth);
        String instanceId = InstanceIds.requireValid(request.instanceId());
        InstanceRegistry row = UiAccess.isAdmin(auth)
                ? registries.requireAnyLive(instanceId)
                : registries.requireOwned(uid, instanceId);
        InstanceCredential credential = credentials.requireByKeyId(row.getKeyId());
        String commandId = monitoring.dispatch(credential, row, request.method(), request.params(), uid)
                .commandId();
        return ApiResponse.success(new UiCommandResp(commandId));
    }
}
