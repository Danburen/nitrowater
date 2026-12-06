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
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Covers the DB-only counters and the literal-keyword paging contract. */
class InstanceOpsServiceTest {

    private final InstanceCredentialRepository credentials = mock(InstanceCredentialRepository.class);
    private final InstanceRegistryRepository registries = mock(InstanceRegistryRepository.class);
    private final InstanceCommandAuditRepository audits = mock(InstanceCommandAuditRepository.class);
    private final BizUserService users = mock(BizUserService.class);

    private final InstanceOpsService service =
            new InstanceOpsService(credentials, registries, audits, users, false);

    @Test
    void summaryCountsEveryPersistedSignalInTheWindow() {
        when(credentials.count()).thenReturn(9L);
        when(credentials.countByStatus(InstanceCredentialStatus.ACTIVE)).thenReturn(6L);
        when(credentials.countByStatus(InstanceCredentialStatus.REVOKED)).thenReturn(2L);
        when(registries.count()).thenReturn(30L);
        when(registries.countByRemovedAtIsNull()).thenReturn(24L);
        when(registries.countByRemovedAtIsNullAndLastSeenAtAfter(any())).thenReturn(11L);
        when(registries.countActiveOwners(any())).thenReturn(4L);
        when(audits.countByIssuedAtAfter(any())).thenReturn(20L);
        when(audits.countByIssuedAtAfterAndResult(any(), eq(InstanceCommandResult.OK))).thenReturn(15L);
        when(audits.countByIssuedAtAfterAndResult(any(), eq(InstanceCommandResult.ERROR))).thenReturn(3L);
        when(audits.countByIssuedAtAfterAndResult(any(), eq(InstanceCommandResult.TIMEOUT))).thenReturn(2L);

        InstanceOpsSummary summary = service.summary(7);

        assertThat(summary.integrationEnabled()).isFalse();
        assertThat(summary.days()).isEqualTo(7);
        assertThat(summary.credentials()).isEqualTo(9L);
        assertThat(summary.activeCredentials()).isEqualTo(6L);
        assertThat(summary.revokedCredentials()).isEqualTo(2L);
        assertThat(summary.instances()).isEqualTo(30L);
        assertThat(summary.liveInstances()).isEqualTo(24L);
        assertThat(summary.activeInstances()).isEqualTo(11L);
        assertThat(summary.activeUsers()).isEqualTo(4L);
        assertThat(summary.commands()).isEqualTo(20L);
        assertThat(summary.okCommands()).isEqualTo(15L);
        assertThat(summary.errorCommands()).isEqualTo(3L);
        assertThat(summary.timeoutCommands()).isEqualTo(2L);
    }

    @Test
    void activeUsersEscapesWildcardsAndMirrorsDisplayNames() {
        Instant seen = Instant.parse("2026-11-28T10:00:00Z");
        PageRequest pageable = PageRequest.of(0, 20);
        when(registries.activeUsers(any(), eq("ali\\%ce"), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(new View(7L, 2L, seen)), pageable, 1));
        BizUser profile = new BizUser();
        profile.setUid(7L);
        profile.setUsername("alice");
        profile.setNickname("Alice");
        when(users.profiles(List.of(7L))).thenReturn(Map.of(7L, profile));

        Page<InstanceActiveUserRow> page = service.activeUsers(7, "ali%ce", 0, 20);

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).singleElement().satisfies(row -> {
            assertThat(row.uid()).isEqualTo(7L);
            assertThat(row.username()).isEqualTo("alice");
            assertThat(row.nickname()).isEqualTo("Alice");
            assertThat(row.instanceCount()).isEqualTo(2L);
            assertThat(row.lastSeenAt()).isEqualTo(seen);
        });
        verify(registries).activeUsers(any(), eq("ali\\%ce"), eq(pageable));
    }

    /** Minimal projection row; the repository returns the same shape from its aggregate query. */
    private record View(Long uid, long instanceCount, Instant lastSeenAt) implements InstanceActiveUserView {
        @Override
        public Long getUid() {
            return uid;
        }

        @Override
        public long getInstanceCount() {
            return instanceCount;
        }

        @Override
        public Instant getLastSeenAt() {
            return lastSeenAt;
        }
    }
}
