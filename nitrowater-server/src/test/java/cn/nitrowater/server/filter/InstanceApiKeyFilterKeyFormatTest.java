package cn.nitrowater.server.filter;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import cn.nitrowater.server.infra.enums.InstanceScope;
import cn.nitrowater.server.service.instance.InstanceCredentialService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Locks the key format accepted by the plugin API gate: nw_ only, legacy nw_live_ is rejected. */
class InstanceApiKeyFilterKeyFormatTest {

    private final InstanceCredentialService credentials = mock(InstanceCredentialService.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final InstanceApiKeyFilter filter = new InstanceApiKeyFilter(credentials, true);

    @Test
    void acceptsNewNwPrefix() throws Exception {
        String key = "nw_" + "A".repeat(43);
        stubCredential(key);

        MockHttpServletRequest request = request(key);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(credentials).markUsed(1L);
    }

    @Test
    void rejectsLegacyNwLivePrefix() throws Exception {
        String key = "nw_live_" + "A".repeat(43);

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(key), response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("instance_unauthorized");
        verify(credentials, never()).verify(anyString());
        verifyNoInteractions(chain);
    }

    private void stubCredential(String key) {
        InstanceCredential credential = new InstanceCredential();
        credential.setId(1L);
        credential.setStatus(InstanceCredentialStatus.ACTIVE);
        credential.setScopes(InstanceScope.serialize(Set.of(InstanceScope.TELEMETRY_WRITE)));
        when(credentials.verify(key)).thenReturn(Optional.of(credential));
    }

    private static MockHttpServletRequest request(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/public/instance/heartbeat");
        request.addHeader("Authorization", "Bearer " + key);
        return request;
    }
}
