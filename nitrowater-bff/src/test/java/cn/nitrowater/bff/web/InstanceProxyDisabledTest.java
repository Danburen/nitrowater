package cn.nitrowater.bff.web;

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

/** Guards the BFF edge block for the plugin JSON API and its command SSE surface. */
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
        InstanceStreamProxyController controller =
                new InstanceStreamProxyController("http://127.0.0.1:1", 1_000L, false);

        ResponseEntity<StreamingResponseBody> response =
                controller.instanceStream(new MockHttpServletRequest("GET", "/api/public/instance/commands/stream"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(bodyOf(response)).contains("instance_integration_disabled");
    }

    private static String bodyOf(ResponseEntity<StreamingResponseBody> response) throws Exception {
        assertThat(response.getBody()).isNotNull();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }
}
