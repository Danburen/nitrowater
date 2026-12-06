package cn.nitrowater.server.infra.specification;

import cn.nitrowater.core.infrastructure.persistence.specification.SpecificationBuilder;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import org.springframework.data.jpa.domain.Specification;

/** JPA filters for the admin instance-credential listing. */
public final class InstanceCredentialSpec {

    private InstanceCredentialSpec() {
    }

    /**
     * Matches credentials by status and keyword.
     *
     * @param status  optional lifecycle filter
     * @param keyword optional case-insensitive match on kid / prefix / remark
     * @return the combined specification
     */
    public static Specification<InstanceCredential> of(InstanceCredentialStatus status, String keyword) {
        return SpecificationBuilder.<InstanceCredential>builder()
                .eq("status", status)
                .likeIgnoreCaseAny(keyword, "keyId", "keyPrefix", "remark")
                .build();
    }

    /**
     * Matches only credentials owned by one account — the self-service listing must never see
     * another user's keys even when the caller passes a keyword that matches them.
     *
     * <p>Revoked keys are destroyed credentials: the row stays for auditing, but a caller that does
     * not ask for a status explicitly never sees them. Passing {@code REVOKED} still lists them, so
     * the console's status filter can show what was revoked.</p>
     *
     * @param ownerUid logical owner uid (must be non-null at the caller)
     * @param status   optional lifecycle filter; {@code null} means "everything except revoked"
     * @param keyword  optional case-insensitive match on kid / prefix / remark
     * @return the combined specification
     */
    public static Specification<InstanceCredential> ownerOf(Long ownerUid, InstanceCredentialStatus status,
            String keyword) {
        return SpecificationBuilder.<InstanceCredential>builder()
                .eq("ownerUid", ownerUid)
                .eq("status", status)
                .when(status == null, (root, query, cb) -> cb.notEqual(root.get("status"),
                        InstanceCredentialStatus.REVOKED))
                .likeIgnoreCaseAny(keyword, "keyId", "keyPrefix", "remark")
                .build();
    }
}
