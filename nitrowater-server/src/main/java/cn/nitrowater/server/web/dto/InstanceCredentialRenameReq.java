package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.Size;

/**
 * Payload for renaming (setting / clearing the note of) an instance api-key.
 *
 * @param remark new display name; blank clears the note
 */
public record InstanceCredentialRenameReq(@Size(max = 255) String remark) {
}
