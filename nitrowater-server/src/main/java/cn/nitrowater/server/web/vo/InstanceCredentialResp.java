package cn.nitrowater.server.web.vo;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;

import java.time.Instant;

/**
 * Masked view of an instance api-key for the self-service and admin consoles — never exposes the
 * hash or plaintext.
 *
 * @param id         primary key (used by revoke / instance operations)
 * @param keyId      kid, display id
 * @param status     lifecycle status
 * @param ownerUid   logical owner uid (nullable)
 * @param remark     note (nullable)
 * @param createdAt  issuance time
 * @param revokedAt  revocation time (nullable)
 * @param lastUsedAt last successful authentication (nullable)
 */
public record InstanceCredentialResp(
        Long id,
        String keyId,
        InstanceCredentialStatus status,
        Long ownerUid,
        String remark,
        Instant createdAt,
        Instant revokedAt,
        Instant lastUsedAt) {

    /**
     * @param credential credential row
     * @return the masked wire view
     */
    public static InstanceCredentialResp from(InstanceCredential credential) {
        return new InstanceCredentialResp(
                credential.getId(),
                credential.getKeyId(),
                credential.getStatus(),
                credential.getOwnerUid(),
                credential.getRemark(),
                credential.getCreatedAt(),
                credential.getRevokedAt(),
                credential.getLastUsedAt());
    }
}
