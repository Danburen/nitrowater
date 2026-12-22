package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.Size;

/**
 * Payload for issuing a user-level instance api-key (admin only).
 *
 * @param remark   optional admin note (purpose / machine hint)
 * @param ownerUid optional logical owner uid; the key fixes which user owns its instances
 */
public record InstanceCredentialCreateReq(
        @Size(max = 255) String remark,
        Long ownerUid) {
}
