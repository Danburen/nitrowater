package cn.nitrowater.bff.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import cn.nitrowater.bff.security.AccountLoginSuccessHandler;
import cn.nitrowater.bff.security.JsonAuthenticationEntryPoint;
import cn.nitrowater.bff.security.MultiAccountAuthorizedClientRepository;
import cn.nitrowater.bff.security.OidcRpInitiatedLogoutSuccessHandler;
import cn.nitrowater.bff.security.OidcSessionLogoutHandler;
import cn.nitrowater.bff.security.SessionGuardFilter;
import cn.nitrowater.bff.security.UpstreamTokenService;
import cn.nitrowater.core.infrastructure.session.SessionEpochStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.http.HttpMethod;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;

/**
 * BFF security chain.
 *
 * <ul>
 *   <li>OIDC login via the confidential {@code nitrowater} client; the tokens stay server-side
 *       in the Redis-backed session.</li>
 *   <li>The SPA is public (anonymous browsing is allowed); only {@code /api/**} requires a
 *       session, and it answers {@code 401} (not a redirect) so the SPA can react. All data
 *       endpoints MUST live under {@code /api/**}; the reserved {@code /actuator/**} and
 *       {@code /internal/**} prefixes are denied as a fail-closed backstop (only the health probe
 *       is permitted, and it is served by the separate management connector).</li>
 *   <li>CSRF is mandatory for cookie auth: the token is exposed through the readable
 *       {@code XSRF-TOKEN} cookie so the SPA can echo it in {@code X-XSRF-TOKEN}.</li>
 *   <li>Logout destroys the BFF session (which is what holds the tokens), revokes the refresh
 *       token at the Authorization Server, and then performs RP-Initiated Logout so the upstream
 *       SSO session is destroyed as well. See {@code OidcSessionLogoutHandler} /
 *       {@code OidcRpInitiatedLogoutSuccessHandler}.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            ClientRegistrationRepository clientRegistrationRepository,
            MultiAccountAuthorizedClientRepository authorizedClientRepository,
            AccountLoginSuccessHandler accountLoginSuccessHandler,
            OAuth2AuthorizationRequestResolver switchAccountAuthorizationRequestResolver,
            UpstreamTokenService upstreamTokenService,
            @Value("${app.oidc.registration-id:nitrowater}") String registrationId,
            SessionEpochStore sessionEpochStore,
            @Value("${app.session.absolute:30d}") Duration sessionAbsolute,
            @Value("${app.post-logout-redirect-uri:}") String postLogoutRedirectUri) throws Exception {
        // Read the raw (unmasked) token from the cookie and accept it verbatim in the header,
        // which is what a same-origin SPA does; the request attribute name is fixed so the
        // CsrfCookieFilter below can force the deferred token to be written to the cookie.
        CsrfTokenRequestAttributeHandler csrfRequestHandler = new CsrfTokenRequestAttributeHandler();
        csrfRequestHandler.setCsrfRequestAttributeName("_csrf");

        // Logout: rotate+revoke the server-held tokens (stashing a fresh id_token), then perform
        // RP-Initiated Logout at the Authorization Server so the SSO session is destroyed too.
        OidcSessionLogoutHandler oidcSessionLogoutHandler = new OidcSessionLogoutHandler(
                authorizedClientRepository, upstreamTokenService);
        OidcRpInitiatedLogoutSuccessHandler oidcLogoutSuccessHandler =
                new OidcRpInitiatedLogoutSuccessHandler(clientRegistrationRepository, registrationId, "/",
                        postLogoutRedirectUri);

        http
                .authorizeHttpRequests(a -> a
                        // ASYNC / ERROR are continuations of an already-authorized request. The SSE
                        // relays (/api/ui/stream, /api/public/instance/commands/stream) end through
                        // an async dispatch where the session is no longer present; without this the
                        // finished stream would be denied after its response was committed.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        // Anonymous public endpoints are reachable without a session. Abuse is
                        // bounded downstream, not here: the business service rate-limits its
                        // sandbox/AI paths, and the resource service applies @RateLimit per client
                        // IP to every /api/public/resource* endpoint.
                        .requestMatchers("/api/public/**").permitAll()
                        // Probe endpoint only. It is served by the separate management connector
                        // (management.server.port=9080) which compose does not publish, so it never
                        // reaches the browser; permitting it here keeps the healthcheck working if
                        // the two ports are ever collapsed into one.
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**")
                        .permitAll()
                        // Everything else under /actuator/** plus /internal/** stays denied as the
                        // structural backstop — a new handler under those prefixes cannot leak.
                        .requestMatchers("/actuator/**", "/internal/**").denyAll()
                        // Convention: ALL data endpoints live under /api/** (gated above). Everything
                        // else is the public SPA surface (index.html, hashed /assets bundles, history-mode
                        // deep links) plus OIDC plumbing (/oauth2/**, /login/**, /logout, /error) and the
                        // anonymous, self-scoped /bff/me.
                        // Account pool: /add starts a fresh authorization and is public because it
                        // only redirects; the rest expose or mutate server-side token state.
                        .requestMatchers("/bff/accounts/add").permitAll()
                        .requestMatchers("/bff/accounts/**").authenticated()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .oauth2Login(oauth2 -> oauth2
                        .successHandler(accountLoginSuccessHandler)
                        .authorizationEndpoint(endpoint -> endpoint
                                .authorizationRequestResolver(switchAccountAuthorizationRequestResolver)))
                .headers(headers -> headers
                        // Let the resource handlers own Cache-Control for static files (hashed
                        // assets long-cache, index.html no-cache). Spring Security's default
                        // global "no-store" would otherwise overwrite them at response commit.
                        .cacheControl(cache -> cache.disable())
                        // Dynamic session/API responses must not be cached. Public resource bytes are
                        // the one exception: the resource service owns their Cache-Control (it is the
                        // only component that knows the presign TTL), and a second `no-store` here
                        // would silently disable the only caching policy in the system.
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                request -> {
                                    String uri = request.getRequestURI();
                                    return uri.startsWith("/bff/")
                                            || (uri.startsWith("/api/")
                                                    && !uri.startsWith("/api/public/resource/"));
                                },
                                new StaticHeadersWriter("Cache-Control", "no-store"))))
                .exceptionHandling(ex ->
                        ex.defaultAuthenticationEntryPointFor(
                                new JsonAuthenticationEntryPoint(),
                                request -> request.getRequestURI().startsWith("/api/")
                        )
                )
                .logout(logout -> logout
                        .addLogoutHandler(oidcSessionLogoutHandler)
                        .logoutSuccessHandler(oidcLogoutSuccessHandler)
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("BFFSESSION", "XSRF-TOKEN"))
                .csrf(csrf -> csrf
                        // VeloChatX is a server-side plugin with no session and no CSRF token. Its
                        // heartbeat / status / result POSTs are authenticated by the api-key at the
                        // business service, so only this narrow prefix skips the cookie CSRF check.
                        .ignoringRequestMatchers("/api/public/instance/**")
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(csrfRequestHandler))
                .addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
                // Keep the session honest: revocation epoch (Redis), absolute age, device fingerprint.
                .addFilterAfter(new SessionGuardFilter(sessionEpochStore, sessionAbsolute),
                        SecurityContextHolderFilter.class);
        return http.build();
    }

    /**
     * Forces the deferred {@link CsrfToken} to be resolved so the {@code XSRF-TOKEN} cookie is
     * written on the response; the SPA reads that cookie and sends it back as {@code X-XSRF-TOKEN}.
     */
    static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain filterChain) throws ServletException, IOException {
            CsrfToken csrfToken = (CsrfToken) request.getAttribute("_csrf");
            if (csrfToken != null) {
                csrfToken.getToken();
            }
            filterChain.doFilter(request, response);
        }
    }
}
