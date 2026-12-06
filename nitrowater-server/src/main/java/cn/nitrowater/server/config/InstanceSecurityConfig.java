package cn.nitrowater.server.config;

import cn.nitrowater.core.web.ApiResponseAccessDeniedHandler;
import cn.nitrowater.core.web.ApiResponseAuthenticationEntryPoint;
import cn.nitrowater.server.filter.InstanceApiKeyFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

/**
 * Dedicated security chain for the bare instance api-key API.
 *
 * <p>{@code /api/public/instance/**} is intentionally carved out of the JWT chain: VeloChatX is a
 * server-side plugin and cannot obtain an OIDC session. It still authenticates — through
 * {@link InstanceApiKeyFilter} — so no other {@code /api/public/**} endpoint becomes weaker.</p>
 */
@Configuration
public class InstanceSecurityConfig {

    /** Must win over the default JWT chain declared in {@link SecurityConfig}. */
    @Bean
    @Order(1)
    public SecurityFilterChain instanceApiKeyChain(HttpSecurity http, InstanceApiKeyFilter apiKeyFilter)
            throws Exception {
        http
                .securityMatcher("/api/public/instance/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(new ApiResponseAuthenticationEntryPoint())
                        .accessDeniedHandler(new ApiResponseAccessDeniedHandler()))
                .addFilterBefore(apiKeyFilter, AnonymousAuthenticationFilter.class)
                // ASYNC / ERROR are continuations of an already-authenticated request. Without this,
                // the command stream (SseEmitter) is re-authorized when its async dispatch runs at the
                // end of its life: the api-key filter is a OncePerRequestFilter and skips async
                // dispatches, so the chain sees no principal and answers 403 to an already-committed
                // SSE response ("Unable to handle the Spring Security Exception ... already committed").
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .anyRequest().hasRole("INSTANCE"));
        return http.build();
    }

    /**
     * A {@code Filter} bean is auto-registered by the servlet container as well as added to the
     * security chain; that would run the api-key lookup twice per request.
     *
     * @param apiKeyFilter the filter owned by the chain
     * @return a registration that keeps the filter out of the container's global chain
     */
    @Bean
    public FilterRegistrationBean<InstanceApiKeyFilter> instanceApiKeyFilterRegistration(
            InstanceApiKeyFilter apiKeyFilter) {
        FilterRegistrationBean<InstanceApiKeyFilter> registration =
                new FilterRegistrationBean<>(apiKeyFilter);
        registration.setEnabled(false);
        return registration;
    }
}
