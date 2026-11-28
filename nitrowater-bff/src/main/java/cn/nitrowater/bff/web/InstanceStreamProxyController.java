package cn.nitrowater.bff.web;

import cn.nitrowater.bff.security.BffTokenService;
import cn.nitrowater.bff.security.ReauthRequiredException;
import cn.nitrowater.bff.security.SessionGuardFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * Chunk-by-chunk SSE proxy for the two remote-monitoring streams.
 *
 * <p>The generic {@code /api/**} proxy copies responses in fixed-size buffers, which would batch SSE
 * frames. These mappings are more specific and flush after every read. The downstream call happens
 * before the response is committed, so a 401/403/409 keeps its JSON error body instead of turning into
 * an unparseable {@code text/event-stream}.</p>
 */
@RestController
public class InstanceStreamProxyController {

    private static final long STREAM_READ_TIMEOUT_MS = 180_000L;

    private final RestClient serverRestClient;
    private final BffTokenService tokens;

    public InstanceStreamProxyController(
            @Value("${app.rs.base-url}") String rsBaseUrl,
            @Value("${app.api.connect-timeout-ms:3000}") long connectTimeoutMs,
            @Value("${app.api.read-timeout-ms:45000}") long readTimeoutMs,
            BffTokenService tokens) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(Math.max(readTimeoutMs, STREAM_READ_TIMEOUT_MS)));
        this.serverRestClient = RestClient.builder().baseUrl(rsBaseUrl).requestFactory(requestFactory).build();
        this.tokens = tokens;
    }

    /**
     * VeloChatX command stream: the plugin's bearer api-key is passed through verbatim.
     *
     * @param request inbound request (query string and {@code Last-Event-ID} must survive)
     * @return the SSE stream, or the downstream JSON error
     */
    @GetMapping(path = "/api/public/instance/commands/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> instanceStream(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || authorization.isBlank()) {
            return jsonError(HttpStatus.UNAUTHORIZED,
                    "{\"success\":false,\"code\":\"instance_unauthorized\",\"message\":\"Missing Bearer api-key\",\"data\":null}");
        }
        return relay(request, authorization, false, null);
    }

    /**
     * Browser stream: uses the normal OIDC session so the SPA never sees a token.
     *
     * @param request        inbound request
     * @param response       outgoing response (refreshed tokens are written back here)
     * @param authentication BFF session principal
     * @return the SSE stream, or a session-expired / downstream error response
     */
    @GetMapping(path = "/api/ui/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> browserStream(HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response, Authentication authentication) {
        String accessToken;
        try {
            accessToken = tokens.accessToken(authentication, request, response);
        } catch (ReauthRequiredException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .headers(ReauthResponse.headers(ex.reason()))
                    .body(output -> output.write(ReauthResponse.body(ex.reason())));
        }
        return relay(request, "Bearer " + accessToken, true, authentication);
    }

    /** Preflights downstream, then streams the body or relays a JSON error verbatim. */
    private ResponseEntity<StreamingResponseBody> relay(HttpServletRequest request, String authorization,
            boolean isBrowserSession, Authentication authentication) {
        String path = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        if (path == null || path.isBlank()) {
            path = request.getRequestURI();
        }
        String query = request.getQueryString();
        String target = query == null || query.isEmpty() ? path : path + "?" + query;

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, authorization);
        headers.setAccept(List.of(MediaType.TEXT_EVENT_STREAM));
        String lastEventId = request.getHeader("Last-Event-ID");
        if (lastEventId != null) {
            headers.set("Last-Event-ID", lastEventId);
        }
        headers.set("X-Forwarded-For", request.getRemoteAddr());

        ResponseEntity<Resource> upstream = serverRestClient.get()
                .uri(target)
                .headers(all -> all.addAll(headers))
                .exchange((upstreamRequest, upstreamResponse) -> {
                    InputStream input = upstreamResponse.getBody();
                    Resource body = input == null ? null : new InputStreamResource(input);
                    HttpHeaders forwarded = new HttpHeaders();
                    if (upstreamResponse.getStatusCode().value() == 401 && isBrowserSession
                            && authentication != null) {
                        SessionGuardFilter.invalidate(request);
                        forwarded.set("X-Auth-Reason", "upstream_unauthorized");
                        forwarded.add(HttpHeaders.SET_COOKIE, SessionCookies.expired().toString());
                    }
                    return ResponseEntity.status(upstreamResponse.getStatusCode())
                            .headers(forwarded)
                            .body(body);
                });

        if (!upstream.getStatusCode().is2xxSuccessful()) {
            byte[] bytes = read(upstream.getBody()).getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.status(upstream.getStatusCode())
                    .headers(upstream.getHeaders())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(output -> output.write(bytes));
        }

        StreamingResponseBody stream = output -> {
            Resource body = upstream.getBody();
            if (body == null) {
                return;
            }
            try (InputStream input = body.getInputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read == 0) {
                        continue;
                    }
                    output.write(buffer, 0, read);
                    output.flush();
                }
            }
        };
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Accel-Buffering", "no")
                .body(stream);
    }

    /** Returns a small JSON error before any SSE bytes have been written. */
    private static ResponseEntity<StreamingResponseBody> jsonError(HttpStatus status, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(output -> output.write(bytes));
    }

    private static String read(Resource resource) {
        if (resource == null) {
            return "";
        }
        try (InputStream input = resource.getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return "";
        }
    }
}
