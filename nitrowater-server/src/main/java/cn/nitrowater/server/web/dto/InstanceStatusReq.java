package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * The 5s status report, enabled only while a browser is watching the instance.
 *
 * @param v         protocol version
 * @param instanceId V-generated UUID
 * @param seq       V-side monotonic counter
 * @param timestamp report time as epoch milliseconds
 * @param data      status payload (bounded to 2KB by the controller, never persisted)
 */
public record InstanceStatusReq(
        @PositiveOrZero int v,
        @NotBlank @Size(max = 128)
        @Pattern(regexp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        String instanceId,
        @PositiveOrZero long seq,
        @PositiveOrZero long timestamp,
        JsonNode data) {
}
