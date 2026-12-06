package cn.nitrowater.server.infra.repository;

import cn.nitrowater.server.infra.entity.InstanceCommandAudit;
import cn.nitrowater.server.infra.enums.InstanceCommandResult;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

/** Persistence for {@link InstanceCommandAudit} (metadata only). */
public interface InstanceCommandAuditRepository extends JpaRepository<InstanceCommandAudit, Long> {

    /**
     * @param commandId stable command id
     * @return the audit row, if any
     */
    Optional<InstanceCommandAudit> findByCommandId(String commandId);

    /**
     * @param from start of the reporting window (exclusive)
     * @return commands issued in the window
     */
    long countByIssuedAtAfter(Instant from);

    /**
     * @param from   start of the reporting window (exclusive)
     * @param result command outcome
     * @return commands with this outcome in the window
     */
    long countByIssuedAtAfterAndResult(Instant from, InstanceCommandResult result);
}
