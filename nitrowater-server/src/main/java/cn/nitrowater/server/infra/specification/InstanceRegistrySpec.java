package cn.nitrowater.server.infra.specification;

import cn.nitrowater.core.infrastructure.persistence.specification.SpecificationBuilder;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import org.springframework.data.jpa.domain.Specification;

/** JPA filters for the admin instance-registry listing. */
public final class InstanceRegistrySpec {

    private InstanceRegistrySpec() {
    }

    /**
     * Matches live instances of a credential by keyword.
     *
     * @param keyId   credential kid (required)
     * @param keyword optional case-insensitive match on display name / instance id / boot id
     * @return the combined specification
     */
    public static Specification<InstanceRegistry> of(String keyId, String keyword) {
        return SpecificationBuilder.<InstanceRegistry>builder()
                .eq("keyId", keyId)
                .where((root, query, cb) -> cb.isNull(root.get("removedAt")))
                .likeIgnoreCaseAny(keyword, "displayName", "instanceId", "bootId")
                .build();
    }

    /**
     * Matches live instances owned by one user (browser surface, non-admin users).
     *
     * @param ownerUid logical owner uid
     * @param keyword  optional case-insensitive match
     * @return the combined specification
     */
    public static Specification<InstanceRegistry> ownerOf(Long ownerUid, String keyword) {
        return SpecificationBuilder.<InstanceRegistry>builder()
                .eq("ownerUid", ownerUid)
                .where((root, query, cb) -> cb.isNull(root.get("removedAt")))
                .likeIgnoreCaseAny(keyword, "displayName", "instanceId", "bootId")
                .build();
    }

    /**
     * Matches every live instance (admin browser surface).
     *
     * @param keyword optional case-insensitive match
     * @return the combined specification
     */
    public static Specification<InstanceRegistry> allOf(String keyword) {
        return SpecificationBuilder.<InstanceRegistry>builder()
                .where((root, query, cb) -> cb.isNull(root.get("removedAt")))
                .likeIgnoreCaseAny(keyword, "displayName", "instanceId", "bootId")
                .build();
    }
}
