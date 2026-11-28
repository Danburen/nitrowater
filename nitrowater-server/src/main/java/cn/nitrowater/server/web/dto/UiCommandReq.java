package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * Admin request to invoke one whitelisted RPC method on a remote instance.
 *
 * @param instanceId target instance UUID
 * @param method     V-side RPC method name
 * @param params     JSON parameters (may be {@code null})
 */
public record UiCommandReq(
        @NotBlank @Size(max = 128) String instanceId,
        @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9_]{0,63}") String method,
        JsonNode params) {
}
