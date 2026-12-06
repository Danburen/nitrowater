package cn.nitrowater.server.filter;

import cn.nitrowater.core.web.ApiResponseWriter;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import cn.nitrowater.server.infra.enums.InstanceScope;
import cn.nitrowater.server.infra.exception.InstanceCodes;
import cn.nitrowater.server.security.InstanceAuthentication;
import cn.nitrowater.server.service.instance.InstanceCredentialService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Authenticates the bare {@code Authorization: Bearer nw_<43 chars>} header on the instance API.
 *
 * <p>This is the only authentication mechanism on {@code /api/public/instance/**}: no OIDC session,
 * cookie, CSRF token or device fingerprint is involved. Rejections are written straight to the
 * response in the project's {@code ApiResponse} shape, because they happen before any controller.</p>
 *
 * <p>The integration kill switch is checked first, before any credential lookup, so every plugin
 * request (heartbeats, reports, results and the command stream) stops with the same 503 envelope.</p>
 */
@Component
public final class InstanceApiKeyFilter extends OncePerRequestFilter {

    private static final String PATH_PREFIX = "/api/public/instance/";
    private static final String BEARER = "Bearer ";
    private static final String KEY_PREFIX = "nw_";
    private static final int TOKEN_LENGTH = KEY_PREFIX.length() + 43;
    private static final Pattern KEY_BODY = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final InstanceCredentialService credentials;
    private final boolean integrationEnabled;

    public InstanceApiKeyFilter(InstanceCredentialService credentials,
            @Value("${app.instance.integration-enabled:false}") boolean integrationEnabled) {
        this.credentials = credentials;
        this.integrationEnabled = integrationEnabled;
    }

    /** Only the dedicated api-key chain needs to run this filter. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (!integrationEnabled) {
            ApiResponseWriter.error(response, HttpStatus.SERVICE_UNAVAILABLE.value(),
                    InstanceCodes.DISABLED, "VeloChatX instance integration is disabled");
            return;
        }
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)) {
            reject(response, "Missing Bearer api-key");
            return;
        }
        String rawKey = header.substring(BEARER.length());
        if (rawKey.length() != TOKEN_LENGTH || !rawKey.startsWith(KEY_PREFIX)
                || !KEY_BODY.matcher(rawKey.substring(KEY_PREFIX.length())).matches()) {
            reject(response, "Malformed api-key");
            return;
        }
        Optional<InstanceCredential> found = credentials.verify(rawKey);
        if (found.isEmpty()) {
            reject(response, "Unknown or revoked api-key");
            return;
        }
        InstanceCredential credential = found.get();
        Set<InstanceScope> scopes = InstanceScope.parse(credential.getScopes());
        // A rotated key stays useful for telemetry during the grace window, but must never execute
        // commands again; dropping the scope here is the single enforcement point.
        if (credential.getStatus() == InstanceCredentialStatus.ROTATED) {
            scopes.remove(InstanceScope.RPC_EXECUTE);
        }
        Set<GrantedAuthority> authorities = new LinkedHashSet<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_INSTANCE"));
        scopes.forEach(scope -> authorities.add(new SimpleGrantedAuthority(scope.authority())));
        SecurityContextHolder.getContext()
                .setAuthentication(new InstanceAuthentication(credential, authorities));
        credentials.markUsed(credential.getId());
        chain.doFilter(request, response);
    }

    /** Writes a stable 401 envelope; the HTTP status only signals infrastructure. */
    private static void reject(HttpServletResponse response, String message) throws IOException {
        ApiResponseWriter.error(response, 401, InstanceCodes.UNAUTHORIZED, message);
    }
}
