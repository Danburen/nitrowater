package cn.nitrowater.bff.web;

import cn.nitrowater.bff.security.BffTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Guards the BFF edge block for both the plugin JSON API and its two SSE surfaces. */
class InstanceProxyDisabledTest {

    @Test
    void jsonProxyReturns503EnvelopeBeforeForwarding() throws Exception {
        InstanceProxyController controller =
                new InstanceProxyController("http://127.0.0.1:1", 1_000L, 1_000L, false);

        ResponseEntity<Resource> response = controller.proxy(
                new MockHttpServletRequest("POST", "/api/public/instance/heartbeat"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getBody()).isNotNull();
        assertThat(new String(response.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8))
                .contains("instance_integration_disabled");
    }

    @Test
    void pluginStreamReturnsJsonErrorBeforeSseBytes() throws Exception {
        InstanceStreamProxyController controller = new InstanceStreamProxyController(
                "http://127.0.0.1:1", 1_000L, 1_000L, false, mock(BffTokenService.class));

        ResponseEntity<StreamingResponseBody> response =
                controller.instanceStream(new MockHttpServletRequest("GET", "/api/public/instance/commands/stream"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(bodyOf(response)).contains("instance_integration_disabled");
    }

    @Test
    void browserStreamReturnsJsonErrorBeforeTokenLookup() throws Exception {
        BffTokenService tokens = mock(BffTokenService.class);
        InstanceStreamProxyController controller = new InstanceStreamProxyController(
                "http://127.0.0.1:1", 1_000L, 1_000L, false, tokens);

        ResponseEntity<StreamingResponseBody> response = controller.browserStream(
                new MockHttpServletRequest("GET", "/api/ui/stream"), new org.springframework.mock.web.MockHttpServletResponse(),
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                        .authenticated("42", null, java.util.List.of()));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(bodyOf(response)).contains("instance_integration_disabled");
        verifyNoInteractions(tokens);
    }

    private static String bodyOf(ResponseEntity<StreamingResponseBody> response) throws Exception {
        assertThat(response.getBody()).isNotNull();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }
}
