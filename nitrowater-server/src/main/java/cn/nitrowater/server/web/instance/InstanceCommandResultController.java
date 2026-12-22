package cn.nitrowater.server.web.instance;

import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.security.InstanceAuthentication;
import cn.nitrowater.server.service.instance.InstanceCommandService;
import cn.nitrowater.server.service.instance.InstanceKey;
import cn.nitrowater.server.service.instance.InstanceSessionRegistry;
import cn.nitrowater.server.web.dto.InstanceCommandResultReq;
import cn.nitrowater.server.web.vo.InstanceResultAck;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * V → N result channel for read-only status queries. The SSE channel is strictly one-way
 * (N → V commands); results return as a regular HTTP POST.
 */
@RestController
@RequestMapping("/api/public/instance")
@PreAuthorize("hasRole('INSTANCE')")
public class InstanceCommandResultController {

    private final InstanceCommandService commands;
    private final InstanceSessionRegistry sessions;

    public InstanceCommandResultController(InstanceCommandService commands, InstanceSessionRegistry sessions) {
        this.commands = commands;
        this.sessions = sessions;
    }

    /**
     * @param commandId path copy of the command id
     * @param request   result payload
     * @param auth      api-key authentication
     * @return acknowledgement echoed to V
     */
    @PostMapping("/commands/{commandId}/result")
    public ApiResponse<InstanceResultAck> result(@PathVariable String commandId,
            @Valid @RequestBody InstanceCommandResultReq request, Authentication auth) {
        InstanceCredential credential = InstanceAuthentication.credential(auth);
        if (!commandId.equals(request.commandId())) {
            throw InstanceException.badProtocol("Path and body command ids differ");
        }
        InstanceKey key = sessions.instanceKeyFor(commandId);
        if (key == null || !key.keyId().equals(credential.getKeyId())) {
            throw InstanceException.forbidden("Command does not belong to this api-key");
        }
        commands.complete(commandId, request.result(), request.data(), request.error());
        return ApiResponse.success(new InstanceResultAck(true, commandId));
    }
}
