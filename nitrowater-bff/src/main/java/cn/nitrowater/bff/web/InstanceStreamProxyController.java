package cn.nitrowater.bff.web;

import cn.nitrowater.bff.security.BffTokenService;
import cn.nitrowater.bff.security.ReauthRequiredException;
import cn.nitrowater.bff.security.SessionGuardFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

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

    private static final String DISABLED_JSON =
            "{\"success\":false,\"code\":\"instance_integration_disabled\","
                    + "\"message\":\"VeloChatX instance integration is disabled\",\"data\":null}";

    private final HttpClient httpClient;
    private final String rsBaseUrl;
    private final BffTokenService tokens;
    private final boolean integrationEnabled;

    public InstanceStreamProxyController(
            @Value("${app.rs.base-url}") String rsBaseUrl,
            @Value("${app.api.connect-timeout-ms:3000}") long connectTimeoutMs,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled,
            BffTokenService tokens) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        this.rsBaseUrl = rsBaseUrl;
        this.tokens = tokens;
        this.integrationEnabled = integrationEnabled;
    }

    /**
     * VeloChatX command stream: the plugin's bearer api-key is passed through verbatim.
     *
     * @param request inbound request (query string and {@code Last-Event-ID} must survive)
     * @return the SSE stream, or the downstream JSON error
     */
    @GetMapping(path = "/api/public/instance/commands/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> instanceStream(HttpServletRequest request) {
        if (!integrationEnabled) {
            return jsonError(HttpStatus.SERVICE_UNAVAILABLE, DISABLED_JSON);
        }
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
        if (!integrationEnabled) {
            return jsonError(HttpStatus.SERVICE_UNAVAILABLE, DISABLED_JSON);
        }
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

    /**
     * Preflights downstream with the JDK client directly, then streams the body.
     *
     * <p>Deliberately not {@code RestClient.exchange(...)}: with Spring's client the response body
     * was readable inside the exchange extractor but produced nothing afterwards, so every SSE
     * relayed through it hung with zero bytes. Driving {@code HttpClient} ourselves keeps the
     * upstream body stream untouched from the first byte to the last.</p>
     */
    private ResponseEntity<StreamingResponseBody> relay(HttpServletRequest request, String authorization,
            boolean isBrowserSession, Authentication authentication) {
        String path = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        if (path == null || path.isBlank()) {
            path = request.getRequestURI();
        }
        String query = request.getQueryString();
        String target = rsBaseUrl + (query == null || query.isEmpty() ? path : path + "?" + query);

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(target))
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                .header("X-Forwarded-For", request.getRemoteAddr())
                .GET();
        String lastEventId = request.getHeader("Last-Event-ID");
        if (lastEventId != null) {
            builder.header("Last-Event-ID", lastEventId);
        }

        HttpResponse<InputStream> upstream;
        try {
            // No request timeout: an SSE body is open-ended by design. The downstream emitter closes
            // itself, and the servlet async timeout bounds the relay.
            upstream = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException ex) {
            throw new ResourceAccessException("I/O error opening stream: " + target, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResourceAccessException("Interrupted opening stream: " + target, new IOException(ex));
        }


        if (upstream.statusCode() < 200 || upstream.statusCode() >= 300) {
            byte[] bytes = readAll(upstream.body());
            HttpHeaders forwarded = new HttpHeaders();
            if (upstream.statusCode() == 401 && isBrowserSession && authentication != null) {
                SessionGuardFilter.invalidate(request);
                forwarded.set("X-Auth-Reason", "upstream_unauthorized");
                forwarded.add(HttpHeaders.SET_COOKIE, SessionCookies.expired().toString());
            }
            return ResponseEntity.status(upstream.statusCode())
                    .headers(forwarded)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(output -> output.write(bytes));
        }

        StreamingResponseBody stream = output -> {
            try (InputStream input = upstream.body()) {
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

    /** @return the whole (small) error body, or an empty array when it cannot be read */
    private static byte[] readAll(InputStream input) {
        if (input == null) {
            return new byte[0];
        }
        try (input) {
            return input.readAllBytes();
        } catch (IOException ex) {
            return new byte[0];
        }
    }
}
