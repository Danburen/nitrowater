package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 30s heartbeat sent by the VeloChatX plugin. The first heartbeat registers the instance.
 *
 * @param v             protocol version (currently 1)
 * @param instanceId    V-generated UUID identifying the machine under this key
 * @param bootId        current process UUID, used only for clone diagnostics
 * @param seq           V-side monotonic counter
 * @param startTime     plugin start time as epoch milliseconds
 * @param pluginVersion plugin version for diagnostics
 * @param proxyVersion  remote proxy version for diagnostics
 */
public record InstanceHeartbeatReq(
        @PositiveOrZero int v,
        @NotBlank @Size(max = 128)
        @Pattern(regexp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        String instanceId,
        @Size(max = 128) String bootId,
        @PositiveOrZero long seq,
        @PositiveOrZero long startTime,
        @Size(max = 64) String pluginVersion,
        @Size(max = 64) String proxyVersion) {
}
