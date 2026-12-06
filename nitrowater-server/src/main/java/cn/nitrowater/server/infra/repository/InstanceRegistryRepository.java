package cn.nitrowater.server.infra.repository;

import cn.nitrowater.server.infra.entity.InstanceRegistry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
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

    /** @return number of instances that were never soft-deleted */
    long countByRemovedAtIsNull();

    /**
     * @param from start of the reporting window (exclusive)
     * @return live instances that reported inside the window
     */
    long countByRemovedAtIsNullAndLastSeenAtAfter(Instant from);

    /**
     * @param from start of the reporting window (exclusive)
     * @return distinct owners with at least one live instance reporting inside the window
     */
    @Query("select count(distinct r.ownerUid) from InstanceRegistry r "
            + "where r.removedAt is null and r.ownerUid is not null and r.lastSeenAt >= :from")
    long countActiveOwners(@Param("from") Instant from);

    /**
     * Read model for the admin active-user report. Paging stays in the database; the fixed order is
     * written here because an aggregate alias cannot be expressed through a request-supplied
     * {@code Sort}.
     *
     * @param from     start of the reporting window (inclusive)
     * @param q        escaped display-name / uid keyword (blank means no constraint)
     * @param pageable zero-based page plus size (sort ignored)
     * @return one page of owners, busiest first, uid as the unique tie-breaker
     */
    @Query(value = "select r.ownerUid as uid, count(r.id) as instanceCount, "
            + "max(r.lastSeenAt) as lastSeenAt from InstanceRegistry r "
            + "left join BizUser u on u.uid = r.ownerUid "
            + "where r.removedAt is null and r.ownerUid is not null and r.lastSeenAt >= :from "
            + "and (:q = '' or lower(coalesce(u.username, '')) like lower(concat('%', :q, '%')) escape '\\' "
            + "or lower(coalesce(u.nickname, '')) like lower(concat('%', :q, '%')) escape '\\' "
            + "or str(r.ownerUid) like concat('%', :q, '%') escape '\\') "
            + "group by r.ownerUid order by count(r.id) desc, r.ownerUid asc",
            countQuery = "select count(distinct r.ownerUid) from InstanceRegistry r "
                    + "left join BizUser u on u.uid = r.ownerUid "
                    + "where r.removedAt is null and r.ownerUid is not null and r.lastSeenAt >= :from "
                    + "and (:q = '' or lower(coalesce(u.username, '')) like lower(concat('%', :q, '%')) escape '\\' "
                    + "or lower(coalesce(u.nickname, '')) like lower(concat('%', :q, '%')) escape '\\' "
                    + "or str(r.ownerUid) like concat('%', :q, '%') escape '\\')")
    Page<InstanceActiveUserView> activeUsers(@Param("from") Instant from, @Param("q") String q,
            Pageable pageable);
}
