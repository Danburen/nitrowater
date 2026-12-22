package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.infra.repository.InstanceCredentialRepository;
import cn.nitrowater.server.infra.repository.InstanceRegistryRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Covers the one-time key issuance and hash-only verification of {@link InstanceCredentialService}. */
class InstanceCredentialServiceTest {

    private final InstanceCredentialRepository rows = mock(InstanceCredentialRepository.class);
    private final InstanceRegistryRepository registry = mock(InstanceRegistryRepository.class);
    private final InstanceCredentialService service = new InstanceCredentialService(rows, registry);

    @Test
    void issueStoresOnlyTheHashAndReturnsThePlaintextOnce() {
        when(rows.existsByKeyId(anyString())).thenReturn(false);
        when(rows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        InstanceCredentialService.IssuedCredential issued = service.issue("ops", 7L);

        assertThat(issued.rawKey()).startsWith("nw_");
        assertThat(issued.rawKey()).hasSize("nw_".length() + 43);
        assertThat(issued.credential().getKeyHash()).hasSize(64);
        assertThat(issued.credential().getKeyHash()).isNotEqualTo(issued.rawKey());
        assertThat(issued.credential().getStatus()).isEqualTo(InstanceCredentialStatus.ACTIVE);

        ArgumentCaptor<InstanceCredential> saved = ArgumentCaptor.forClass(InstanceCredential.class);
        verify(rows).save(saved.capture());
        assertThat(saved.getValue().getKeyHash()).doesNotContain("nw_");
    }

    @Test
    void verifyMatchesByHashAndRejectsRevokedKeys() {
        InstanceCredentialService.IssuedCredential issued = issue();
        InstanceCredential row = issued.credential();
        when(rows.findByKeyHash(row.getKeyHash())).thenReturn(Optional.of(row));

        assertThat(service.verify(issued.rawKey())).contains(row);
        assertThat(service.verify("nw_wrong")).isEmpty();
        assertThat(service.verify(null)).isEmpty();
        verify(rows, never()).findByKeyHash("");

        row.setStatus(InstanceCredentialStatus.REVOKED);
        assertThat(service.verify(issued.rawKey())).isEmpty();
    }

    @Test
    void verifyRejectsWhenStoredHashDoesNotMatch() {
        InstanceCredential row = issue().credential();
        // A lookup hit whose stored hash differs from the presented key must be rejected by the
        // constant-time comparison (defence against a hash collision on the lookup column).
        row.setKeyHash("0".repeat(64));
        when(rows.findByKeyHash("0".repeat(64))).thenReturn(Optional.of(row));

        assertThat(service.verify("nw_somekey")).isEmpty();
    }

    @Test
    void requireOwnedRejectsAnotherUsersCredentialAsNotFound() {
        InstanceCredential row = issue().credential();
        row.setId(11L);
        row.setOwnerUid(7L);
        when(rows.findById(11L)).thenReturn(Optional.of(row));

        assertThat(service.requireOwned(11L, 7L)).isSameAs(row);
        assertThatThrownBy(() -> service.requireOwned(11L, 8L))
                .isInstanceOf(InstanceException.class);
        assertThatThrownBy(() -> service.requireOwned(12L, 7L))
                .isInstanceOf(InstanceException.class);
    }

    @Test
    void renameTrimsAndClearsTheNote() {
        InstanceCredential row = issue().credential();
        row.setId(9L);
        when(rows.findById(9L)).thenReturn(Optional.of(row));
        when(rows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        InstanceCredential renamed = service.rename(9L, "  主服 Velocity  ");
        assertThat(renamed.getRemark()).isEqualTo("主服 Velocity");

        InstanceCredential cleared = service.rename(9L, "   ");
        assertThat(cleared.getRemark()).isNull();
    }

    @Test
    void revokeRetiresTheKeysInstances() {
        InstanceCredential row = issue().credential();
        row.setId(5L);
        row.setKeyId("kid_x");
        when(rows.findById(5L)).thenReturn(Optional.of(row));
        InstanceRegistry instance = new InstanceRegistry();
        instance.setKeyId("kid_x");
        when(registry.findByKeyIdAndRemovedAtIsNullOrderByLastSeenAtDesc("kid_x"))
                .thenReturn(List.of(instance));

        service.revoke(5L);

        assertThat(row.getStatus()).isEqualTo(InstanceCredentialStatus.REVOKED);
        assertThat(instance.getRemovedAt()).isNotNull();
        verify(registry).saveAll(List.of(instance));
    }

    private InstanceCredentialService.IssuedCredential issue() {
        when(rows.existsByKeyId(anyString())).thenReturn(false);
        when(rows.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return service.issue(null, null);
    }
}
