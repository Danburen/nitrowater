package cn.nitrowater.server.security;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.exception.InstanceException;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;
import java.util.Objects;

/**
 * Authentication produced by the instance api-key filter.
 *
 * <p>The principal is the persisted credential (never the plaintext key). The token name is the kid,
 * so logs and audit trails can identify a key without ever printing its secret.</p>
 */
public final class InstanceAuthentication extends AbstractAuthenticationToken {

    private final InstanceCredential credential;

    /**
     * @param credential authenticated credential row
     * @param authorities {@code ROLE_INSTANCE} plus the granted {@code SCOPE_*} authorities
     */
    public InstanceAuthentication(InstanceCredential credential,
            Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.credential = Objects.requireNonNull(credential, "credential");
        setAuthenticated(true);
    }

    /**
     * @param authentication current security context
     * @return the credential behind an instance request
     * @throws InstanceException when the request was not authenticated by the api-key filter
     */
    public static InstanceCredential credential(Authentication authentication) {
        if (authentication instanceof InstanceAuthentication instance) {
            return instance.credential;
        }
        throw InstanceException.unauthorized("Instance api-key required");
    }

    /** @return no secret is kept on the token */
    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return credential;
    }

    @Override
    public String getName() {
        return credential.getKeyId();
    }
}
