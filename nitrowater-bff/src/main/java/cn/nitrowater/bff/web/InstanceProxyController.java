package cn.nitrowater.bff.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

/**
 * Dedicated proxy for the VeloChatX instance JSON API.
 *
 * <p>Unlike the generic {@code /api/**} proxy this path has no browser session: the api-key header is
 * forwarded verbatim and no access token is minted. 409/403 envelopes must pass through untouched
 * because the plugin branches on their {@code code}.</p>
 *
 * <p>When integration is switched off the request is rejected here, before any upstream call, with
 * the same envelope the resource server would have produced.</p>
 */
@RestController
@RequestMapping("/api/public/instance")
public class InstanceProxyController {

    private static final String DISABLED_JSON =
            "{\"success\":false,\"code\":\"instance_integration_disabled\","
                    + "\"message\":\"VeloChatX instance integration is disabled\",\"data\":null}";

    private final RestClient serverRestClient;
    private final boolean integrationEnabled;

    public InstanceProxyController(
            @Value("${app.rs.base-url}") String rsBaseUrl,
            @Value("${app.api.connect-timeout-ms:3000}") long connectTimeoutMs,
            @Value("${app.api.read-timeout-ms:45000}") long readTimeoutMs,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.serverRestClient = RestClient.builder().baseUrl(rsBaseUrl).requestFactory(requestFactory).build();
        this.integrationEnabled = integrationEnabled;
    }

    /**
     * @param request inbound plugin request
     * @return the downstream response, with the same status and JSON body
     * @throws IOException when the request body cannot be streamed
     */
    @RequestMapping("/**")
    public ResponseEntity<Resource> proxy(HttpServletRequest request) throws IOException {
        if (!integrationEnabled) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ByteArrayResource(DISABLED_JSON.getBytes(StandardCharsets.UTF_8)));
        }
        String path = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        if (path == null || path.isBlank()) {
            path = request.getRequestURI();
        }
        String query = request.getQueryString();
        String target = query == null || query.isEmpty() ? path : path + "?" + query;

        RestClient.RequestBodySpec spec = serverRestClient
                .method(HttpMethod.valueOf(request.getMethod()))
                .uri(target);
        spec.headers(headers -> ProxyHeaders.forEachForwardedHeader(request, headers::add));
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null) {
            spec.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        spec.header("X-Forwarded-For", request.getRemoteAddr());

        long contentLength = request.getContentLengthLong();
        if (contentLength != 0 && (contentLength > 0 || hasRequestBody(request.getMethod()))) {
            spec.body(new StreamingResource(request.getInputStream(), contentLength));
        }

        return spec.exchange((upstreamRequest, upstreamResponse) -> {
            HttpHeaders headers = new HttpHeaders();
            upstreamResponse.getHeaders().forEach((name, values) -> {
                if (ProxyHeaders.isRelayableResponseHeader(name)
                        && !name.toLowerCase(Locale.ROOT).startsWith("access-control-")) {
                    headers.put(name, values);
                }
            });
            InputStream stream = upstreamResponse.getBody();
            Resource body = stream == null ? null : new StreamingResource(stream,
                    upstreamResponse.getHeaders().getContentLength());
            return ResponseEntity.status(upstreamResponse.getStatusCode()).headers(headers).body(body);
        });
    }

    /**
     * @param method HTTP verb
     * @return whether it may carry a body of unknown length
     */
    private static boolean hasRequestBody(String method) {
        return "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method);
    }

    /** A one-shot body with a known length, so the JDK client does not switch to chunked encoding. */
    private static final class StreamingResource extends InputStreamResource {

        private final long contentLength;

        private StreamingResource(InputStream inputStream, long contentLength) {
            super(inputStream);
            this.contentLength = contentLength;
        }

        @Override
        public long contentLength() {
            return contentLength;
        }
    }
}
