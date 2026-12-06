package cn.nitrowater.server.filter;

import cn.nitrowater.server.service.instance.InstanceCredentialService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Guards the fail-closed kill switch on the authoritative server-side plugin filter. */
class InstanceApiKeyFilterDisabledTest {

    @Test
    void disabledRejectsBeforeCredentialLookup() throws Exception {
        InstanceCredentialService credentials = mock(InstanceCredentialService.class);
        FilterChain chain = mock(FilterChain.class);
        InstanceApiKeyFilter filter = new InstanceApiKeyFilter(credentials, false);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/public/instance/heartbeat");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("\"success\":false")
                .contains("instance_integration_disabled");
        verifyNoInteractions(credentials, chain);
    }
}
