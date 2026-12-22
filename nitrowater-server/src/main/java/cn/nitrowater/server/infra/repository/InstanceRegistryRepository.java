package cn.nitrowater.server.infra.repository;

import cn.nitrowater.server.infra.entity.InstanceRegistry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

/** Persistence for {@link InstanceRegistry}. */
public interface InstanceRegistryRepository
        extends JpaRepository<InstanceRegistry, Long>, JpaSpecificationExecutor<InstanceRegistry> {

    /**
     * @param keyId      credential kid
     * @param instanceId V-generated UUID
     * @return the live row for this instance, if any
     */
    Optional<InstanceRegistry> findByKeyIdAndInstanceIdAndRemovedAtIsNull(String keyId, String instanceId);

    /**
     * Finds a row regardless of its soft-delete state, so a removed instance can be rebound without
     * colliding with the unique {@code (key_id, instance_id)} index.
     *
     * @param keyId      credential kid
     * @param instanceId V-generated UUID
     * @return the row, if one ever existed for this pair
     */
    Optional<InstanceRegistry> findByKeyIdAndInstanceId(String keyId, String instanceId);

    /**
     * @param ownerUid    logical owner uid
     * @param instanceId  V-generated UUID
     * @return the owner's live row for this instance, if any
     */
    Optional<InstanceRegistry> findByOwnerUidAndInstanceIdAndRemovedAtIsNull(Long ownerUid, String instanceId);

    /**
     * @param instanceId V-generated UUID
     * @return all live rows using this UUID (normally one)
     */
    List<InstanceRegistry> findByInstanceIdAndRemovedAtIsNull(String instanceId);

    /**
     * @param keyId credential kid
     * @return number of instances still occupying a slot for this key
     */
    long countByKeyIdAndRemovedAtIsNull(String keyId);

    /**
     * @param ownerUid    owner uid
     * @param displayName candidate display name
     * @return whether a live instance of this owner already uses the name
     */
    boolean existsByOwnerUidAndDisplayNameAndRemovedAtIsNull(Long ownerUid, String displayName);

    /**
     * @param keyId credential kid
     * @return all live instances for the key, most recently seen first
     */
    List<InstanceRegistry> findByKeyIdAndRemovedAtIsNullOrderByLastSeenAtDesc(String keyId);
}
