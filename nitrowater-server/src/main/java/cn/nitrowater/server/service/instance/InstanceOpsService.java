package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.entity.BizUser;
import cn.nitrowater.server.infra.enums.InstanceCommandResult;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import cn.nitrowater.server.infra.repository.InstanceActiveUserView;
import cn.nitrowater.server.infra.repository.InstanceCommandAuditRepository;
import cn.nitrowater.server.infra.repository.InstanceCredentialRepository;
import cn.nitrowater.server.infra.repository.InstanceRegistryRepository;
import cn.nitrowater.server.service.BizUserService;
import cn.nitrowater.server.web.vo.InstanceActiveUserRow;
import cn.nitrowater.server.web.vo.InstanceOpsSummary;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Read-only operational statistics for the VeloChatX integration.
 *
 * <p>Every figure comes from the three persisted instance tables. Status payloads stay in memory, so
 * "active" is a heartbeat-based signal, never a live player count. No new table or migration is
 * needed for these counters.</p>
 */
@Service
public class InstanceOpsService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_DAYS = 366;

    private final InstanceCredentialRepository credentials;
    private final InstanceRegistryRepository registries;
    private final InstanceCommandAuditRepository audits;
    private final BizUserService users;
    private final boolean integrationEnabled;

    public InstanceOpsService(InstanceCredentialRepository credentials,
            InstanceRegistryRepository registries,
            InstanceCommandAuditRepository audits,
            BizUserService users,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled) {
        this.credentials = credentials;
        this.registries = registries;
        this.audits = audits;
        this.users = users;
        this.integrationEnabled = integrationEnabled;
    }

    /**
     * @param days requested window length, clamped to 1..366
     * @return platform-wide counters for that window
     */
    @Transactional(readOnly = true)
    public InstanceOpsSummary summary(int days) {
        int window = normalizeDays(days);
        Instant from = Instant.now().minus(Duration.ofDays(window));
        return new InstanceOpsSummary(
                integrationEnabled,
                window,
                credentials.count(),
                credentials.countByStatus(InstanceCredentialStatus.ACTIVE),
                credentials.countByStatus(InstanceCredentialStatus.REVOKED),
                registries.count(),
                registries.countByRemovedAtIsNull(),
                registries.countByRemovedAtIsNullAndLastSeenAtAfter(from),
                registries.countActiveOwners(from),
                audits.countByIssuedAtAfter(from),
                audits.countByIssuedAtAfterAndResult(from, InstanceCommandResult.OK),
                audits.countByIssuedAtAfterAndResult(from, InstanceCommandResult.ERROR),
                audits.countByIssuedAtAfterAndResult(from, InstanceCommandResult.TIMEOUT));
    }

    /**
     * @param days requested window length, clamped to 1..366
     * @param q    optional username / nickname / uid keyword
     * @param page zero-based page index
     * @param size requested page size, clamped to 1..100
     * @return one page of owners, busiest first, with mirrored display names
     */
    @Transactional(readOnly = true)
    public Page<InstanceActiveUserRow> activeUsers(int days, String q, int page, int size) {
        Instant from = Instant.now().minus(Duration.ofDays(normalizeDays(days)));
        Page<InstanceActiveUserView> rows = registries.activeUsers(from, likeParam(q),
                PageRequest.of(Math.max(0, page), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));
        Map<Long, BizUser> profiles = users.profiles(
                rows.getContent().stream().map(InstanceActiveUserView::getUid).toList());
        return rows.map(row -> {
            BizUser profile = profiles.get(row.getUid());
            return new InstanceActiveUserRow(row.getUid(),
                    profile == null ? null : profile.getUsername(),
                    profile == null ? null : profile.getNickname(),
                    row.getInstanceCount(), row.getLastSeenAt());
        });
    }

    /** @return a window length the queries can safely use */
    private static int normalizeDays(int days) {
        return Math.max(1, Math.min(days, MAX_DAYS));
    }

    /** Escapes LIKE wildcards so a keyword is matched literally. */
    private static String likeParam(String q) {
        if (q == null || q.isBlank()) {
            return "";
        }
        return q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
