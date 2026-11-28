package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * Result posted back by V after executing an SSE command.
 *
 * @param commandId command id carried in the SSE frame
 * @param result    {@code OK} / {@code ERROR} / {@code TIMEOUT}
 * @param data      result payload (memory only, never persisted)
 * @param error     optional error text
 */
public record InstanceCommandResultReq(
        @NotBlank @Size(max = 64) String commandId,
        @NotBlank @Size(max = 16) String result,
        JsonNode data,
        @Size(max = 512) String error) {
}
